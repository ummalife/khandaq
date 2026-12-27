package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.IOException;
import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.NetworkDiagnosticsReportTest.bare;
import static com.zoffcc.applications.trifa.NetworkDiagnosticsReportTest.body;
import static com.zoffcc.applications.trifa.NetworkDiagnosticsReportTest.source;
import static com.zoffcc.applications.trifa.ToxThreadTasksTest.callsIn;
import static com.zoffcc.applications.trifa.ToxThreadTasksTest.count;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (Android NET-09, docs/NETWORK.md rules 66, 67, 69 and 70): where the service ends the pauses of its loop
 * (LoopPause), how the return of battery saving goes, and where toxcore's word reaches the check of a return
 * (ReturnCheck) and the meter of the pauses (PauseMeter). The order of the return: its pause ends, so toxcore drops the
 * links the friends dropped and forgets the relays' stalls; then the friends and our node are read again; then, after
 * more than 30 s with the screen on, the 15 s of the relays' check and our node connecting; then the pass of the return
 * and the first tox_iterate; and only then toxcore's online may end the bootstrap, unless the check still holds. A
 * pause of the loop that is a return to the screen (ScreenReturn), in every build, has the same check from the gate of
 * the tox_iterate: its pause ends first, and the pass of the return goes while toxcore says our node is online.
 */
public class LoopPauseWiringTest
{
    private static String code(final String file) throws IOException
    {
        return bare(AntispamOnRequestTest.code(source(file)));
    }

    @Test
    public void the_gate_ends_the_pause_right_before_toxcores_loop_and_keeps_the_end_of_each_tox_iterate()
            throws IOException
    {
        final String service = code("TrifaToxService.java");
        assertEquals("{if(NetworkHold.held()){return;}"
                     + "finallongpaused_ms=loop_pause.ends(LoopPause.Kind.LOOP,tox_session_number.get(),"
                     + "SystemClock.elapsedRealtime(),SystemClock.uptimeMillis(),System.currentTimeMillis());"
                     + "finalScreenReturn.Checkcheck=screen_return.before(paused_ms,tox_session_number.get(),"
                     + "SystemClock.elapsedRealtime());"
                     + "if(check!=ScreenReturn.Check.NONE)"
                     + "{screen_return_starts(check==ScreenReturn.Check.AFTER_THE_END);}"
                     + "try{MainActivity.tox_iterate();}"
                     + "finally{loop_pause.iterated(tox_session_number.get(),SystemClock.elapsedRealtime(),"
                     + "SystemClock.uptimeMillis());"
                     + "if(check==ScreenReturn.Check.AT_THE_END){ReturnCheck.SHARED.socketsRead();}}}",
                     body(service, "staticvoidtox_iterate_unless_held()"));
        assertTrue(service.contains("staticfinalPauseMeterpause_meter=newPauseMeter();"));
        assertTrue(service.contains(
                "staticfinalLoopPauseloop_pause=newLoopPause(newLoopPause.Natives(){"
                + "@OverridepubliclongdropQuietFriendLinks(){returnMainActivity.tox_khandaq_drop_quiet_friend_links();}"
                + "@OverridepublicvoidforgetRelayStalls(){tcp_relay_stalls.forgetSoon();}"
                + "@OverridepublicintselfConnection(){returnMainActivity.tox_self_get_connection_status();}"
                + "},pause_meter,what->NetworkDiagnosticsLog.log(\"loop_pause\",what));"));
        // The native is declared once, and called there only, behind the load check of LoopPause.
        assertEquals(1, count(code("MainActivity.java"),
                              "publicstaticnativelongtox_khandaq_drop_quiet_friend_links();"));
        assertEquals(Collections.singletonMap("TrifaToxService.java", 1),
                     callsIn(Pattern.compile("\\btox_khandaq_drop_quiet_friend_links\\s*\\("), "MainActivity.java"));
        // The pauses end in the gate and at the return of battery saving only.
        assertEquals(Collections.singletonMap("TrifaToxService.java", 2),
                     callsIn(Pattern.compile("\\bloop_pause\\.ends\\s*\\("), null));
        assertEquals(Collections.singletonMap("TrifaToxService.java", 1),
                     callsIn(Pattern.compile("\\bloop_pause\\.iterated\\s*\\("), null));
    }

    @Test
    public void the_return_of_battery_saving_ends_its_pause_before_the_friends_and_our_node_are_read()
            throws IOException
    {
        final String service = code("TrifaToxService.java");
        final int back = service.indexOf("append_logger_msg(TAG+\"::\"+\"finishBATTERYSAVINGSMODE,connectingagain\");");
        assertTrue(back > 0);
        final String ret = service.substring(back, service.indexOf("else{PowerSignals.sleeper.sleep(", back));
        final int ends = ret.indexOf("finallongpaused_ms=end_battery_saving_pause();update_friends_and_groups();");
        final int status = ret.indexOf("intTOX_CONNECTION_a=tox_self_get_connection_status();"
                                       + "global_self_connection_status=TOX_CONNECTION_a;");
        final int check = ret.indexOf("if((paused_ms>LoopPause.CHECK_AFTER_MS)&&PowerSignals.pacer.isScreenOn())"
                                      + "{finallongback_ms=SystemClock.elapsedRealtime();"
                                      + "bootstrap_planner.doubtConnectedRelays(back_ms);"
                                      + "ReturnCheck.SHARED.returned(TOX_CONNECTION_a!=TOX_CONNECTION_NONE.value,"
                                      + "back_ms);}");
        final int pass = ret.indexOf("bootstrap_me(true);");
        final int first = ret.indexOf("try{tox_iterate_unless_held();}catch(Throwablet){t.printStackTrace();}"
                                      + "ReturnCheck.SHARED.socketsRead();check_if_still_bootstrapping();");
        assertTrue(ret, ends > 0 && ends < status && status < check && check < pass && pass < first);
        assertEquals(1, count(ret, "update_friends_and_groups();"));
        assertEquals(1, count(ret, "bootstrap_me("));
        // Held, no pause ends, as in the gate.
        assertEquals("{if(NetworkHold.held()){return-1L;}"
                     + "returnloop_pause.ends(LoopPause.Kind.BATTERY,tox_session_number.get(),"
                     + "SystemClock.elapsedRealtime(),SystemClock.uptimeMillis(),System.currentTimeMillis());}",
                     body(service, "staticlongend_battery_saving_pause()"));
        assertEquals(Collections.singletonMap("TrifaToxService.java", 1),
                     callsIn(Pattern.compile("\\bend_battery_saving_pause\\s*\\(\\s*\\)\\s*;"), null));
        // The screen as the pacer of the loop last heard it.
        assertEquals("{returnscreenOn;}", body(code("IteratePacer.java"), "booleanisScreenOn()"));
    }

    @Test
    public void a_pause_of_the_loop_that_is_a_return_to_the_screen_has_the_check_of_the_return_of_battery_saving()
            throws IOException
    {
        final String service = code("TrifaToxService.java");
        // One in the app, on the screen as the pacer of the loop last heard it, asked in the gate alone.
        assertTrue(service.contains(
                "staticfinalScreenReturnscreen_return=newScreenReturn(()->PowerSignals.pacer.isScreenOn());"));
        assertEquals(Collections.singletonMap("TrifaToxService.java", 1),
                     callsIn(Pattern.compile("\\bnew\\s+ScreenReturn\\s*\\("), null));
        assertEquals(Collections.singletonMap("TrifaToxService.java", 1),
                     callsIn(Pattern.compile("\\bscreen_return\\.before\\s*\\("), null));
        assertEquals(2, count(service, "screen_return_starts("));
        // For 15 s the passes plan as offline, from before the pass of the return; the check starts with toxcore's
        // status of our node, with the sockets read at once when the loop has turned since the end of the pause.
        // Online, what reads our node reads it again, and the pass of the return goes at once; offline, the passes go
        // by their backoff as before.
        assertEquals("{finallongback_ms=SystemClock.elapsedRealtime();"
                     + "finalintstatus=tox_self_get_connection_status();"
                     + "finalbooleanonline=status!=TOX_CONNECTION_NONE.value;"
                     + "bootstrap_planner.doubtConnectedRelays(back_ms);"
                     + "ReturnCheck.SHARED.returned(online,back_ms);"
                     + "if(sockets_read){ReturnCheck.SHARED.socketsRead();}"
                     + "NetworkDiagnosticsLog.log(\"screen_return\",\"screen=\"+(sockets_read?\"came_on\":\"on\")"
                     + "+\"status=\"+NetworkDiagnosticsReport.connectionName(status));"
                     + "if(online){own_node_shown_changed();bootstrap_me(true);}}",
                     body(service, "privatestaticvoidscreen_return_starts(finalbooleansockets_read)"));
        // The sockets read: after the first tox_iterate of the return of battery saving, after the tox_iterate of a
        // pause that ends with the screen on, and at once when the screen came on after the end.
        assertEquals(3, count(service, "ReturnCheck.SHARED.socketsRead();"));
    }

    @Test
    public void a_stale_online_ends_no_bootstrap_while_the_check_holds_and_the_loop_asks_again_at_its_end()
            throws IOException
    {
        final String service = code("TrifaToxService.java");
        assertTrue(body(service, "privatevoidcheck_if_still_bootstrapping()").startsWith(
                "{try{if(tox_self_get_connection_status()!=TOX_CONNECTION_NONE.value){"
                + "if(ReturnCheck.SHARED.selfChecking(SystemClock.elapsedRealtime())){"
                + "append_logger_msg(TAG+\"::check_if_still_bootstrapping:checking\");}"
                + "else{bootstrapping=false;append_logger_msg(TAG+\"::check_if_still_bootstrapping:false\");"
                + "ReconnectBackoffCoordinator.get().onConnectionRestored();"
                + "ConnectionQualityMonitor.get().onBootstrapFinished(true);}}"
                + "elseif(bootstrapping){ConnectionQualityMonitor.get().onBootstrapFinished(false);}"));
        final int loop = service.indexOf("while(!stop_me){");
        final int end = service.indexOf("HelperGeneric.update_savedata_file_wrapper_if_due();"
                                        + "if(ReturnCheck.SHARED.takeEnd(SystemClock.elapsedRealtime()))"
                                        + "{check_if_still_bootstrapping();own_node_shown_changed();}"
                                        + "tox_iteration_interval_ms=PowerSignals.iterate_sleep_ms();", loop);
        assertTrue(loop > 0 && end > loop);
        assertEquals(1, count(service, "ReturnCheck.SHARED.takeEnd("));
        // What reads our node reads it again, as after toxcore's own word on it.
        assertEquals("{WakeService.get().poke();HelperGroup.observe_own_node();"
                     + "ProfileTabConnectionIndicator.updateAsync();AirRepository.requestRefresh();"
                     + "AirNoNetworkBand.nodeChanged();}",
                     body(service, "privatestaticvoidown_node_shown_changed()"));
    }

    @Test
    public void toxcores_word_reaches_the_check_and_the_meter_before_anything_reads_it() throws IOException
    {
        final String main = code("MainActivity.java");
        final String self = body(main, "staticvoidandroid_tox_callback_self_connection_status_cb_method("
                                       + "inta_TOX_CONNECTION)");
        assertTrue(self, self.contains("global_self_connection_status=a_TOX_CONNECTION;"
                                       + "TrifaToxService.own_node_said(a_TOX_CONNECTION);WakeService.get().poke();"));
        assertTrue(self, self.indexOf("TrifaToxService.own_node_said(")
                         < self.indexOf("HelperGroup.observe_own_node("));
        final String friend = body(main, "staticvoidandroid_tox_callback_friend_connection_status_cb_method("
                                         + "longfriend_number,inta_TOX_CONNECTION)");
        // With the link as the app last had it from toxcore: from none to TCP or UDP it is brought up.
        assertTrue(friend, friend.contains("FriendListf=main_get_friend(friend_number);"
                                           + "TrifaToxService.friend_link_said("
                                           + "f==null?TOX_CONNECTION_NONE.value:f.TOX_CONNECTION_real,"
                                           + "a_TOX_CONNECTION);if(f!=null){"));
        assertTrue(friend, friend.indexOf("TrifaToxService.friend_link_said(")
                           < friend.indexOf("f.TOX_CONNECTION_real=a_TOX_CONNECTION;"));
        // One call each, from its callback; the service holds the method and calls it nowhere.
        final Map<String, Integer> once = new TreeMap<>();
        once.put("MainActivity.java", 1);
        once.put("TrifaToxService.java", 1);
        assertEquals(once, callsIn(Pattern.compile("\\bown_node_said\\s*\\("), null));
        assertEquals(once, callsIn(Pattern.compile("\\bfriend_link_said\\s*\\("), null));

        final String service = code("TrifaToxService.java");
        assertEquals("{ReturnCheck.SHARED.ownNodeSaid(tox_connection);"
                     + "pause_meter.ownNode(tox_connection,SystemClock.elapsedRealtime());}",
                     body(service, "staticvoidown_node_said(finalinttox_connection)"));
        assertEquals("{if(FileResume.friendCameBack(connection_before,tox_connection))"
                     + "{ReturnCheck.SHARED.friendLinkUp();}"
                     + "pause_meter.friendLink(tox_connection!=TOX_CONNECTION_NONE.value,"
                     + "SystemClock.elapsedRealtime());}",
                     body(service, "staticvoidfriend_link_said(finalintconnection_before,finalinttox_connection)"));
    }

    @Test
    public void the_app_reads_our_node_in_one_place_and_the_check_there() throws IOException
    {
        assertEquals("{returnReturnCheck.SHARED.ownNode(AirModel.NetworkState.from("
                     + "TRIFAGlobals.global_self_connection_status,TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY,"
                     + "NetworkConnectivityMonitor.defaultNetworkLost(),RestrictedNetworkMode.MODE.restricted()),"
                     + "SystemClock.elapsedRealtime());}",
                     body(code("AirNetworkActivity.java"), "staticAirModel.NetworkStatestateNow()"));
        // The chat list too, held in its first seconds online until the contacts' reports settle (PRS-03).
        assertTrue(code("AirRepository.java").contains(
                "finalAirModel.NetworkStatenetwork=OWN_NODE_SHOWN.ownNode(AirNetworkActivity.stateNow(),"
                + "latest.loaded,SystemClock.elapsedRealtime());"));
        // The check starts at the return of battery saving and at a return to the screen from a pause of the loop
        // (ScreenReturn), and the shown state reads the one of the app.
        assertEquals(Collections.singletonMap("TrifaToxService.java", 2),
                     callsIn(Pattern.compile("\\bReturnCheck\\.SHARED\\.returned\\s*\\("), null));
    }
}
