package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.IOException;

import static com.zoffcc.applications.trifa.NetworkDiagnosticsReportTest.bare;
import static com.zoffcc.applications.trifa.NetworkDiagnosticsReportTest.body;
import static com.zoffcc.applications.trifa.NetworkDiagnosticsReportTest.source;
import static com.zoffcc.applications.trifa.RestrictedNetworkMode.Pace.FULL;
import static com.zoffcc.applications.trifa.RestrictedNetworkMode.Pace.SLOW;
import static com.zoffcc.applications.trifa.RestrictedNetworkMode.Pace.WAIT;
import static com.zoffcc.applications.trifa.RestrictedNetworkMode.SLOW_MAX_MS;
import static com.zoffcc.applications.trifa.RestrictedNetworkMode.SLOW_MIN_MS;
import static com.zoffcc.applications.trifa.RestrictedNetworkMode.TRIGGER_MS;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (RU 2026-11, C5): restricted-network mode. A network that lets nothing through for 3 minutes is
 * restricted, one hint for the episode; its passes come every 2 to 5 minutes with the fast set only and never stop;
 * a network change, the foreground, a push wake or the user bring full speed back.
 */
public class RestrictedNetworkModeTest
{
    private static final long SECOND = 1000L;
    private static final long MINUTE = 60L * SECOND;

    /** A mode restricted at {@code TRIGGER_MS}: the network was there from 0 and nothing got through. */
    private static RestrictedNetworkMode restrictedAtTrigger()
    {
        final RestrictedNetworkMode m = new RestrictedNetworkMode();
        assertFalse(m.update(true, false, 0L));
        assertTrue(m.update(true, false, TRIGGER_MS));
        assertTrue(m.restricted());
        return m;
    }

    @Test
    public void a_network_that_lets_nothing_through_for_three_minutes_is_restricted_once()
    {
        final RestrictedNetworkMode m = new RestrictedNetworkMode();
        assertFalse(m.update(true, false, 0L));
        assertFalse(m.update(true, false, TRIGGER_MS - 1L));
        assertFalse(m.restricted());
        assertFalse(m.slow(TRIGGER_MS - 1L));
        // The episode comes once, and stays: one hint, not one per check.
        assertTrue(m.update(true, false, TRIGGER_MS));
        assertTrue(m.restricted());
        assertFalse(m.update(true, false, TRIGGER_MS + 1L));
        assertFalse(m.update(true, false, TRIGGER_MS + 60L * MINUTE));
        assertTrue(m.restricted());
        assertTrue(m.summary(TRIGGER_MS + MINUTE).startsWith("yes for=1m00s episodes=1 pace=slow"));
    }

    @Test
    public void online_or_without_a_network_it_never_comes()
    {
        final RestrictedNetworkMode m = new RestrictedNetworkMode();
        for (long t = 0L; t <= 30L * MINUTE; t += 10L * SECOND)
        {
            assertFalse(m.update(true, true, t));
            assertFalse(m.update(false, false, t + 1L));
        }
        assertFalse(m.restricted());
        assertEquals(FULL, m.pace(30L * MINUTE, 0.5d));
        assertEquals("no episodes=0", m.summary(30L * MINUTE));
    }

    @Test
    public void the_episode_ends_when_the_node_connects_or_the_network_goes_and_a_new_one_counts_afresh()
    {
        final RestrictedNetworkMode m = restrictedAtTrigger();
        final long online = TRIGGER_MS + 5L * MINUTE;
        assertTrue(m.update(true, true, online));
        assertFalse(m.restricted());
        assertFalse(m.slow(online));

        // Offline again on the same network: 3 minutes more before the next episode.
        assertFalse(m.update(true, false, online + SECOND));
        assertFalse(m.update(true, false, online + SECOND + TRIGGER_MS - 1L));
        assertTrue(m.update(true, false, online + SECOND + TRIGGER_MS));
        assertTrue(m.summary(online + SECOND + TRIGGER_MS).contains(" episodes=2 "));

        // The network goes: no longer restricted, it is offline.
        assertTrue(m.update(false, false, online + 10L * MINUTE));
        assertFalse(m.restricted());
    }

    @Test
    public void only_the_node_connecting_restarts_the_clock_not_a_relay() throws IOException
    {
        // docs/NETWORK.md rule 14: a relay can finish its handshake and freeze, so the passes feed the mode nothing;
        // the tox loop's update() with the node's own status is all that restarts the clock.
        for (final java.lang.reflect.Method method : RestrictedNetworkMode.class.getDeclaredMethods())
        {
            assertFalse(method.getName(), method.getName().toLowerCase(java.util.Locale.ROOT).contains("relay"));
        }
        final String service = bare(AntispamOnRequestTest.code(source("TrifaToxService.java")));
        final String pass = body(service, "privatestaticvoidbootstrap_pass(finalbooleanfast_only_asked)");
        assertFalse(pass, pass.contains("RestrictedNetworkMode.MODE.relaysConnected"));
        assertFalse(pass, pass.contains("pass.connected>0"));

        final RestrictedNetworkMode m = new RestrictedNetworkMode();
        m.update(true, false, 0L);
        assertTrue(m.update(true, false, TRIGGER_MS));
        // The node connecting ends it, and the clock starts afresh once it is offline again.
        assertTrue(m.update(true, true, TRIGGER_MS + SECOND));
        assertFalse(m.update(true, false, TRIGGER_MS + 2L * SECOND));
        assertFalse(m.update(true, false, 2L * TRIGGER_MS + SECOND));
        assertTrue(m.update(true, false, 2L * TRIGGER_MS + 2L * SECOND));
    }

    @Test
    public void restricted_a_pass_comes_every_two_to_five_minutes_with_the_fast_set_and_never_stops()
    {
        final RestrictedNetworkMode m = restrictedAtTrigger();
        long t = TRIGGER_MS;
        assertTrue(m.slow(t));
        assertTrue(m.slowPassDue(t));
        assertEquals(SLOW, m.pace(t, 0d));
        // Asked for again before its time (a group, the keepalive, a retry): none.
        assertFalse(m.slowPassDue(t + SLOW_MIN_MS - 1L));
        assertEquals(WAIT, m.pace(t + SLOW_MIN_MS - 1L, 0.5d));
        t += SLOW_MIN_MS;
        assertTrue(m.slowPassDue(t));
        assertEquals(SLOW, m.pace(t, 1d));
        assertEquals(WAIT, m.pace(t + SLOW_MAX_MS - 1L, 0d));
        t += SLOW_MAX_MS;
        // Hours on: still one every 2 to 5 minutes.
        for (int i = 0; i < 100; i++)
        {
            assertTrue(m.slowPassDue(t));
            assertEquals(SLOW, m.pace(t, 0.5d));
            final long gap = SLOW_MIN_MS + (SLOW_MAX_MS - SLOW_MIN_MS) / 2L;
            assertFalse(m.slowPassDue(t + gap - 1L));
            t += gap;
        }
        assertTrue(m.restricted());
    }

    @Test
    public void the_last_pass_before_the_episode_sets_when_the_first_slow_one_comes()
    {
        final RestrictedNetworkMode m = new RestrictedNetworkMode();
        m.update(true, false, 0L);
        final long fullPass = TRIGGER_MS - 10L * SECOND;
        assertEquals(FULL, m.pace(fullPass, 0d));
        m.update(true, false, TRIGGER_MS);
        assertTrue(m.slow(TRIGGER_MS));
        assertFalse(m.slowPassDue(TRIGGER_MS));
        assertEquals(WAIT, m.pace(TRIGGER_MS, 0d));
        assertTrue(m.slowPassDue(fullPass + SLOW_MIN_MS));
    }

    @Test
    public void the_foreground_a_push_or_the_user_bring_full_speed_back_for_three_minutes_and_the_hint_stays()
    {
        for (final RestrictedNetworkMode.Resume why : new RestrictedNetworkMode.Resume[]{
                RestrictedNetworkMode.Resume.FOREGROUND, RestrictedNetworkMode.Resume.PUSH_WAKE,
                RestrictedNetworkMode.Resume.MANUAL})
        {
            final RestrictedNetworkMode m = restrictedAtTrigger();
            final long at = TRIGGER_MS + 30L * SECOND;
            assertEquals(SLOW, m.pace(TRIGGER_MS, 0d));
            // True: the passes were slow, so the caller asks for one now.
            assertTrue(why.name(), m.resume(why, at));
            assertFalse(m.slow(at));
            assertEquals(FULL, m.pace(at, 0d));
            assertEquals(FULL, m.pace(at + SECOND, 0d));
            // Already at full speed: nothing more to ask for.
            assertFalse(m.resume(why, at + 2L * SECOND));
            assertTrue(m.summary(at + 2L * SECOND).contains(" pace=full for="));
            // Same network, same episode: the hint stays, and the pace slows once more 3 minutes on.
            assertTrue(m.restricted());
            assertFalse(m.update(true, false, at + 2L * SECOND + TRIGGER_MS - 1L));
            assertFalse(m.slow(at + 2L * SECOND + TRIGGER_MS - 1L));
            assertTrue(m.slow(at + 2L * SECOND + TRIGGER_MS));
        }
    }

    @Test
    public void another_network_ends_the_episode_and_gets_its_own_three_minutes()
    {
        final RestrictedNetworkMode m = restrictedAtTrigger();
        final long change = TRIGGER_MS + 4L * MINUTE;
        assertTrue(m.resume(RestrictedNetworkMode.Resume.NETWORK_CHANGE, change));
        assertTrue(m.update(true, false, change + SECOND));
        assertFalse(m.restricted());
        assertEquals(FULL, m.pace(change + SECOND, 0d));
        assertFalse(m.update(true, false, change + TRIGGER_MS - 1L));
        assertTrue(m.update(true, false, change + TRIGGER_MS));

        // A resume while not restricted changes nothing.
        final RestrictedNetworkMode calm = new RestrictedNetworkMode();
        assertFalse(calm.resume(RestrictedNetworkMode.Resume.FOREGROUND, 0L));
        assertFalse(calm.resume(RestrictedNetworkMode.Resume.NETWORK_CHANGE, SECOND));
        assertFalse(calm.restricted());
    }

    @Test
    public void the_service_the_screens_and_the_wakes_follow_the_mode() throws IOException
    {
        final String service = bare(AntispamOnRequestTest.code(source("TrifaToxService.java")));
        final String check = body(service, "privatevoidcheck_if_need_bootstrap_again()");
        // Through a proxy the mode stays off (C7): the proxy is the way through, and the Network screen says how.
        assertTrue(check, check.contains("finalbooleannetwork=HAVE_INTERNET_CONNECTIVITY"
                                         + "&&!NetworkConnectivityMonitor.defaultNetworkLost()"
                                         + "&&!bootstrap_through_proxy();"));
        final int update = check.indexOf("RestrictedNetworkMode.MODE.update(network,"
                                         + "global_self_connection_status!=TOX_CONNECTION_NONE.value,now_ms)");
        final int slow = check.indexOf("if(RestrictedNetworkMode.MODE.slow(now_ms))");
        final int due = check.indexOf("if(RestrictedNetworkMode.MODE.slowPassDue(now_ms)){bootstrap_me(true);}return;");
        final int timer = check.indexOf("ReconnectBackoffCoordinator.Reason.OFFLINE_PERIODIC");
        assertTrue(check, update >= 0 && update < slow && slow < due && due < timer);

        final String pass = body(service, "privatestaticvoidbootstrap_pass(finalbooleanfast_only_asked)");
        final int pace = pass.indexOf("RestrictedNetworkMode.MODE.pace(started_ms,Math.random())");
        final int skip = pass.indexOf("if(pace==RestrictedNetworkMode.Pace.WAIT){");
        final int nodes = pass.indexOf("bootstrap_nodes(started_ms)");
        assertTrue(pass, pace >= 0 && pace < skip && skip < nodes);
        assertTrue(pass, pass.contains(
                "finalbooleanfast_only=fast_only_asked||pace==RestrictedNetworkMode.Pace.SLOW;"));
        // Rules 10 and 11 go by the node's own status; "Direct connections only" counts only without a proxy.
        assertTrue(pass, pass.contains("finalbooleanonline=global_self_connection_status!=TOX_CONNECTION_NONE.value;"));
        assertTrue(pass, pass.contains("bootstrap_planner.plan(nodes,report,started_ms,fast_only,"
                                       + "!direct_connections_only(),online);"));
        // The log names relays by tier, ASN and port only.
        assertTrue(pass, pass.contains("BootstrapPlanner.describe(pass.relays,nodes)"));
        assertFalse(pass, pass.contains("+pass.relays+"));

        final String attempt = body(service, "staticvoidon_network_reconnect_attempt(");
        // Rule 13: another network and "Reconnect" start over every time; another network also lets the handshakes
        // begun on the old one out of the budget, and forgets every name looked up on the old one (rule 8).
        assertTrue(attempt, attempt.contains("finallongnow_ms=SystemClock.elapsedRealtime();"
                                             + "bootstrap_planner.startOver(now_ms,reason=="
                                             + "ReconnectBackoffCoordinator.Reason.NETWORK_CHANGE);"
                                             + "if(reason==ReconnectBackoffCoordinator.Reason.NETWORK_CHANGE)"
                                             + "{bootstrap_hosts.forget();own_nodes_watch.forget();}"
                                             + "RestrictedNetworkMode.MODE.resume("));
        // The foreground and a push wake, whenever the node is offline and whatever the pace was, a pass at once
        // with the backoff from its first step; they start over through wake(), at most once per 5 minutes.
        final String resume = body(service, "privatestaticvoidresume_full_speed(");
        assertFalse(resume, resume.contains("if(RestrictedNetworkMode.MODE.resume("));
        assertFalse(resume, resume.contains("startOver("));
        assertTrue(resume, resume.contains("finalbooleanwas_slow=RestrictedNetworkMode.MODE.resume(why,now_ms);"
                                           + "if(is_tox_started&&global_self_connection_status"
                                           + "==TOX_CONNECTION_NONE.value){"
                                           + "finalbooleanstarted_over=bootstrap_planner.wake(now_ms);"));
        assertTrue(resume, resume.contains("ReconnectBackoffCoordinator.get().scheduleReconnect("
                                           + "ReconnectBackoffCoordinator.Reason.BACKGROUND_WAKE,true);}"));

        final String band = bare(AntispamOnRequestTest.code(source("AirBand.java")));
        assertTrue(band.contains("if(started==0&&!restarting){foregroundSinceMs=System.currentTimeMillis();"
                                 + "TrifaToxService.on_app_foreground();}"));
        assertTrue(bare(AntispamOnRequestTest.code(source("WakePush.java"))).contains(
                "caseNUDGE:TrifaToxService.on_push_wake();finalIntentwake=newIntent(WAKE_ACTION);"));
        assertTrue(bare(AntispamOnRequestTest.code(source("PushPreviewReceiver.java")))
                           .contains("if(TrifaToxService.is_tox_started){TrifaToxService.on_push_wake();"));

        assertTrue(bare(AntispamOnRequestTest.code(source("AirNetworkActivity.java"))).contains(
                "NetworkConnectivityMonitor.defaultNetworkLost(),RestrictedNetworkMode.MODE.restricted())"));
        // KHANDAQ (Android NET-09): the list reads our node as the app does everywhere (AirNetworkActivity.stateNow).
        assertTrue(bare(AntispamOnRequestTest.code(source("AirRepository.java"))).contains(
                "OWN_NODE_SHOWN.ownNode(AirNetworkActivity.stateNow(),"));
        assertTrue(bare(AntispamOnRequestTest.code(source("AirUi.java")))
                           .contains("caseRESTRICTED:returncontext.getString(R.string.air_net_restricted);"));
        final String network = bare(AntispamOnRequestTest.code(source("AirNetworkActivity.java")));
        assertTrue(network.contains("caseRESTRICTED:returnR.string.air_network_title_restricted;"));
        assertTrue(network.contains("caseRESTRICTED:meaningRes=R.string.air_network_meaning_restricted;"));
    }
}
