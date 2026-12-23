package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (power, task 10): where the tox loop's savings are wired. These paths need toxcore, the database or a
 * screen, so they are pinned in the source as the other wiring tests do; the decisions themselves are tested in
 * GroupStateCacheTest, MaintenanceScheduleTest, OutboxPollGateTest, NudgeBackoffTest, IteratePacerTest,
 * IterateSleeperTest and FastGroupIterateTest.
 */
public class PowerWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/";

    // ------------------------------------------------------------------ P2: group state and group maintenance

    @Test
    public void every_write_of_group_db_and_of_raw_sql_bumps_the_count_after_it_is_made()
    {
        final String sorm = code("sorm/GroupDB.java");
        final String insert = bare(body(sorm, "public long insert()"));
        assertTrue(insert.contains("insert_pstmt.executeUpdate();OrmaDatabase.group_db_writes.incrementAndGet();"));
        final String execute = bare(body(sorm, "public void execute()"));
        assertTrue(execute.contains("statement.executeUpdate();OrmaDatabase.group_db_writes.incrementAndGet();"));
        final String raw = bare(body(code("sorm/OrmaDatabase.java"), "public static void run_multi_sql("));
        assertTrue(raw.contains("statement.executeUpdate(query);group_db_writes.incrementAndGet();"));
    }

    @Test
    public void left_and_active_are_answered_by_the_cache_with_the_count_taken_before_the_read()
    {
        final String group = code("trifa/HelperGroup.java");
        final String state = bare(body(group, "private static GroupStateCache.State group_state("));
        final int count = state.indexOf("OrmaDatabase.group_db_writes.get()");
        final int get = state.indexOf("group_state_cache.get(db,writes,group_identifier,");
        assertTrue(count >= 0 && get > count);
        assertTrue(state.contains("db.selectFromGroupDB().group_identifierEq(key).limit(1).toList();"));
        assertTrue(bare(body(group, "static boolean is_group_we_left(String group_identifier)"))
                           .contains("returngroup_state(group_identifier).weLeft;"));
        assertTrue(bare(body(group, "static boolean is_group_active(String group_identifier)"))
                           .contains("returngroup_state(group_identifier).active;"));
    }

    @Test
    public void group_maintenance_runs_on_its_schedule_and_group_events_ask_for_it()
    {
        final String group = code("trifa/HelperGroup.java");
        final String maintain = bare(body(group, "static void maintain_all_groups()"));
        assertTrue(maintain.startsWith("if(!is_tox_started||!group_maintenance.due(SystemClock.elapsedRealtime())){return;}"));
        assertTrue(bare(group).contains("newMaintenanceSchedule(GROUP_MAINTENANCE_INTERVAL_MS)"));
        assertEquals(1_000L, HelperGroupConstants.GROUP_MAINTENANCE_INTERVAL_MS);
        for (final String event : new String[]{"static void on_group_members_changed(",
                                               "static void on_group_self_joined(",
                                               "static void on_group_connected(",
                                               "static void on_group_chat_foreground("})
        {
            assertTrue(event, bare(body(group, event)).contains("request_group_maintenance();"));
        }
        // and nothing inside the pass asks for the next one at once
        assertFalse(maintain.contains("request_group_maintenance();"));
    }

    @Test
    public void public_groups_are_no_longer_synced_every_forty_ticks()
    {
        final String group = code("trifa/HelperGroup.java");
        assertFalse(group.contains("group_maintain_tick"));
        final String maintain = bare(body(group, "static void maintain_all_groups()"));
        // the peer sync stays, on its 30 s interval, once for private and once for public groups
        assertEquals(2, count(maintain, "should_run_group_maintenance(group_identifier,group_last_peer_sync_ms,"
                                        + "GROUP_PEER_SYNC_INTERVAL_MS)"));
        assertEquals(2, count(maintain, "sync_group_peers_from_tox_to_db(group_num);"));
    }

    @Test
    public void the_mesh_keepalive_takes_the_snapshot_of_the_health_check_before_it()
    {
        final String group = code("trifa/HelperGroup.java");
        final String keepalive = bare(body(group, "static void maintain_group_mesh_keepalive("));
        assertTrue(keepalive.contains("finalGroupMeshSnapshotcached=group_mesh_snapshot_cache.get("
                                      + "group_identifier.toLowerCase(Locale.ENGLISH));"));
        assertTrue(keepalive.contains("finalGroupMeshSnapshotsnap=(cached!=null)?cached:"
                                      + "compute_group_mesh_snapshot(group_num);"));
        final String maintain = bare(body(group, "static void maintain_all_groups()"));
        int at = 0;
        for (int i = 0; i < 2; i++)
        {
            final int health = maintain.indexOf("maintain_group_mesh_health(group_num,group_identifier,conn,peer_count);", at);
            final int keep = maintain.indexOf("maintain_group_mesh_keepalive(group_num,group_identifier,conn,peer_count);", at);
            assertTrue("pair " + i, health >= 0 && keep > health);
            at = keep + 1;
        }
        // the health check stores the snapshot it takes before any return that follows
        final String health = bare(body(group, "static void maintain_group_mesh_health("));
        final int taken = health.indexOf("finalGroupMeshSnapshotsnap=compute_group_mesh_snapshot(group_num);");
        final int put = health.indexOf("group_mesh_snapshot_cache.put(key,snap);");
        assertTrue(taken >= 0 && put > taken && put < health.indexOf("return;", taken));
    }

    @Test
    public void chat_rows_change_only_while_a_list_is_resumed_and_a_resume_reloads_them()
    {
        final String list = code("trifa/FriendListFragment.java");
        final String modify = bare(body(list, "synchronized void modify_friend("));
        assertTrue(modify.startsWith("AirRepository.requestRefresh();if(!rows_resumed()){return;}"));
        final String resume = bare(body(list, "public void onResume()"));
        final int counted = resume.indexOf("resumed_lists.incrementAndGet();");
        assertTrue(counted >= 0 && counted < resume.indexOf("add_all_friends_clear(0);"));
        assertTrue(bare(body(list, "public void onPause()")).startsWith("resumed_lists.decrementAndGet();"));
        final String row = bare(body(code("trifa/HelperGroup.java"), "static void update_group_in_friendlist(final String group_identifier)"));
        final int guard = row.indexOf("if(!FriendListFragment.rows_resumed()){AirRepository.requestRefresh();return;}");
        assertTrue(guard >= 0 && guard < row.indexOf("orma.selectFromGroupDB()"));
    }

    // ------------------------------------------------------------------ P3: outbox passes only while one can act

    @Test
    public void every_write_of_message_and_group_message_and_of_raw_sql_bumps_the_count_after_it_is_made()
    {
        for (final String table : new String[]{"sorm/Message.java", "sorm/GroupMessage.java"})
        {
            final String sorm = code(table);
            assertTrue(table, bare(body(sorm, "public long insert()"))
                    .contains("insert_pstmt.executeUpdate();OrmaDatabase.message_writes.incrementAndGet();"));
            assertTrue(table, bare(body(sorm, "public void execute()"))
                    .contains("statement.executeUpdate();OrmaDatabase.message_writes.incrementAndGet();"));
        }
        final String raw = bare(body(code("sorm/OrmaDatabase.java"), "public static void run_multi_sql("));
        assertTrue(raw.contains("statement.executeUpdate(query);group_db_writes.incrementAndGet();"
                                + "message_writes.incrementAndGet();"));
    }

    @Test
    public void every_outbox_pass_reads_only_when_the_gate_says_so_and_keeps_its_own_cadence()
    {
        final String service = code("trifa/TrifaToxService.java");
        final String passes = bare(body(service, "private void send_or_resend_pending_messages()"));
        assertTrue(passes.startsWith("finalbooleanpoll=outbox_gate.shouldPoll(System.currentTimeMillis(),"
                                     + "outbox_sequence());"));
        final String[][] stampAndPass = {
                {"last_resend_pending_messages0_ms", "resend_old_messages(null);"},
                {"last_resend_pending_messages1_ms", "resend_v3_messages(null);"},
                {"last_resend_pending_messages2_ms", "resend_v2_messages(false);"},
                {"last_resend_pending_messages3_ms", "resend_v2_messages(true);"},
                {"last_resend_unsent_text_messages_ms", "resend_unsent_text_messages();"},
                {"last_delivery_watchdog_ms", "MessageDeliveryWatchdog.tick();"}};
        for (final String[] pair : stampAndPass)
        {
            assertTrue(pair[1], passes.contains(pair[0] + "=System.currentTimeMillis();if(poll){" + pair[1] + "}"));
            assertEquals(pair[1], 1, count(passes, pair[1]));
        }
        final int check = passes.indexOf("if(poll&&outbox_gate.shouldCheck(System.currentTimeMillis(),"
                                         + "outbox_sequence())){check_outbox();}");
        assertTrue(check > passes.indexOf("MessageDeliveryWatchdog.tick();"));
        // KHANDAQ (task 19A, MSG-22): no pass records the hours a contact is online any more
        assertFalse(service.contains("AirContactMarks."));
        // KHANDAQ (NOT-03, docs/WAKE.md): nor wakes for a text: those wakes are WakeService's, on its own clock
        assertFalse(service.contains("resend_push_for_v3_messages"));

        final String files = bare(body(service, "private void start_queued_filetransfers()"));
        assertTrue(files.contains("finalbooleanpoll=outbox_gate.shouldPoll(System.currentTimeMillis(),"
                                  + "outbox_sequence());"));
        assertTrue(files.contains("pending_ft=!poll?null:orma.selectFromMessage()."));
        assertTrue(files.contains("m_v1=!poll?null:orma.selectFromMessage()."));
        assertEquals(2, count(files, "orma.selectFromMessage()"));
        // group files that wait for a member are in memory, not in a table: not gated
        assertTrue(files.contains("NgcGroupFileTransfer.resumeWaitingSends();"));
    }

    @Test
    public void the_check_reads_a_superset_of_what_every_text_pass_reads()
    {
        final String service = code("trifa/TrifaToxService.java");
        final String check = bare(body(service, "private static void check_outbox()"));
        assertTrue(check.indexOf("finallongbefore=outbox_sequence();") < check.indexOf("orma.selectFromMessage()"));
        // direction + 0 = 1 is direction = 1, read by index_transit_on_Message (TransitIndexTest)
        assertTrue(check.contains("orma.selectFromMessage().directionInTransitEq(1).TRIFA_MESSAGE_TYPEEq("
                                  + "TRIFA_MSG_TYPE_TEXT.value).readEq(false).toList()"));
        assertTrue(check.contains("OutboxPollGate.judge(now,texts,files,HelperGroup.outbox_group_work_pending());"));
        assertTrue(check.contains("outbox_gate.checked(now,before,outbox_sequence(),verdict);"));
        assertTrue(check.contains("outbox_gate.checkFailed();"));
        // every text pass reads only outgoing texts not read yet, so the check's rows hold all of theirs
        for (final String pass : new String[]{"static void resend_v3_messages(final String friend_pubkey)",
                                              "static void resend_old_messages(final String friend_pubkey)",
                                              "static void resend_v2_messages(boolean at_relay)",
                                              "static void resend_unsent_text_messages()"})
        {
            final String body = bare(body(service, pass));
            int at = body.indexOf("orma.selectFromMessage()");
            assertTrue(pass, at >= 0);
            for (; at >= 0; at = body.indexOf("orma.selectFromMessage()", at + 1))
            {
                final String query = body.substring(at, body.indexOf("toList()", at));
                if (query.contains("idEq(m_unsent.id)"))
                {
                    continue; // the tray's re-read of a row already found
                }
                assertTrue(pass, query.contains("directionEq(1)"));
                assertTrue(pass, query.contains("readEq(false)"));
                assertTrue(pass, query.contains("TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_TYPE_TEXT.value)"));
            }
        }
        final String watchdog = bare(code("trifa/MessageDeliveryWatchdog.java"));
        assertTrue(watchdog.contains("orma.selectFromMessage().directionInTransitEq(1).TRIFA_MESSAGE_TYPEEq("
                                     + "TRIFA_MSG_TYPE_TEXT.value).readEq(false)."));
    }

    @Test
    public void group_work_is_read_as_the_watchdog_reads_it()
    {
        final String group = bare(body(code("trifa/HelperGroup.java"), "static boolean outbox_group_work_pending()"));
        final String watchdog = bare(code("trifa/MessageDeliveryWatchdog.java"));
        final String waiting = "orma.selectFromGroupMessage().directionWithIdEq(1).message_id_toxEq(";
        assertTrue(group.contains(waiting + "PENDING_GROUP_MESSAGE_ID_TOX).orderBySent_timestampAsc().limit(20)"));
        assertTrue(watchdog.contains(waiting + "HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX).orderBySent_timestampAsc()"
                                     + ".limit(20)"));
        assertTrue(group.contains("orma.selectFromGroupMessage().directionEq(1).TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_TYPE_TEXT"
                                  + ".value).sync_confirmationsEq(0).orderBySent_timestampAsc().limit(40)"));
        assertTrue(watchdog.contains("orma.selectFromGroupMessage().directionEq(1).TRIFA_MESSAGE_TYPEEq("
                                     + "TRIFA_MSG_TYPE_TEXT.value).sync_confirmationsEq(0)."));
        assertTrue(group.contains("if((group_num>=0)&&(Math.max(0L,tox_group_peer_count(group_num))>1L)){returntrue;}"));
    }

    @Test
    public void a_friend_coming_or_going_and_a_member_coming_or_going_wake_the_gate()
    {
        assertTrue(bare(body(code("trifa/ConnectionHealthMonitor.java"), "static void onFriendConnectionChanged("))
                           .startsWith("TrifaToxService.outbox_gate.wake();"));
        assertTrue(bare(body(code("trifa/HelperGroup.java"), "static void on_group_members_changed("))
                           .contains("TrifaToxService.outbox_gate.wake();"));
    }

    // ------------------------------------------------------------------ P4: no bootstrap for nothing

    @Test
    public void the_background_keepalive_rebootstraps_only_a_node_that_is_offline()
    {
        final String work = bare(body(code("trifa/NetworkKeepAliveWorker.java"), "public Result doWork()"));
        final int guard = work.indexOf("if(TRIFAGlobals.global_self_connection_status!=ToxVars.TOX_CONNECTION"
                                       + ".TOX_CONNECTION_NONE.value){NetworkDiagnosticsLog.log(\"background_wake\","
                                       + "\"online,norebootstrap\");returnResult.success();}");
        assertTrue(guard >= 0);
        assertTrue(work.indexOf("ReconnectBackoffCoordinator.get().scheduleReconnect(") > guard);
    }

    @Test
    public void a_public_group_nudge_backs_off_while_nobody_looks_and_starts_over_when_someone_does()
    {
        final String group = code("trifa/HelperGroup.java");
        final String nudge = bare(body(group, "static void nudge_public_group_dht("));
        assertTrue(nudge.contains("nudge_bootstrap_interval_ms=nudge_backoff.afterNudge(group_dht_nudge_watched(),"
                                  + "Math.random());"));
        assertFalse(nudge.contains("BootstrapPlanner.jitter(20_000L"));
        final String watched = bare(body(group, "private static boolean group_dht_nudge_watched()"));
        assertTrue(watched.startsWith("if(global_showing_anygroupview){returntrue;}"));
        assertTrue(watched.contains("group_post_join_discovery_until_ms.values()"));
        final String reset = bare(body(group, "static void reset_group_dht_nudge_backoff()"));
        assertTrue(reset.contains("nudge_backoff.reset();"));
        assertTrue(reset.contains("nudge_bootstrap_interval_ms=BootstrapPlanner.jitter(NudgeBackoff.BASE_MS,"));
        // it starts over when a group finds its members, back in the app, on another network and on "Reconnect"
        assertTrue(bare(body(group, "static void maintain_all_groups()")).contains(
                "if(group_alone_since_ms.remove(group_identifier)!=null){reset_group_dht_nudge_backoff();}"));
        final String service = code("trifa/TrifaToxService.java");
        assertTrue(bare(body(service, "static void on_app_foreground()"))
                           .contains("HelperGroup.reset_group_dht_nudge_backoff();"));
        final String attempt = bare(body(service, "static void on_network_reconnect_attempt("));
        assertTrue(attempt.contains("RestrictedNetworkMode.Resume.MANUAL,now_ms);"
                                    + "HelperGroup.reset_group_dht_nudge_backoff();}"));
        assertEquals(1, count(attempt, "reset_group_dht_nudge_backoff"));
        assertTrue(attempt.indexOf("reset_group_dht_nudge_backoff") > attempt.indexOf(
                "if(attempt==0&&(reason==ReconnectBackoffCoordinator.Reason.NETWORK_CHANGE"));
    }

    @Test
    public void the_friend_keepalive_keeps_its_thirty_seconds()
    {
        // Not shortened on purpose: Khandaq for Android before this change counts a friend that sends keepalives
        // and is quiet for 60 s as silent, and rebootstraps after three such ticks. Sending ours only to friends
        // quiet for 30 s would leave such peers without one for longer than 60 s.
        final String monitor = code("trifa/ConnectionHealthMonitor.java");
        assertEquals(30_000L, longConstant(monitor, "FRIEND_KEEPALIVE_INTERVAL_MS"));
        assertEquals(60_000L, longConstant(monitor, "FRIEND_SILENT_PROBE_MS"));
    }

    @Test
    public void the_keepalive_tick_asks_toxcore_for_the_friends_and_their_links_not_the_database()
    {
        // PWR-01 (inbox #87): the database read of each friend every 5 s was 7 % of the background's CPU; the
        // decisions on the links toxcore gives are tested in FriendKeepaliveTickTest
        final String monitor = bare(code("trifa/ConnectionHealthMonitor.java"));
        assertTrue(monitor.contains("tickFriendKeepalives(now,TOXCORE_LINKS);"));
        assertTrue(monitor.contains("publiclong[]friendNumbers(){returntox_self_get_friend_list();}"));
        assertTrue(monitor.contains(
                "publicintconnectionStatus(finallongfriendNumber){returntox_friend_get_connection_status(friendNumber);}"));
        assertTrue(monitor.contains(
                "publicbooleansendKeepalive(finallongfriendNumber){returnConnectionHealthMonitor.sendKeepalive(friendNumber);}"));
        assertFalse(monitor.contains("is_friend_online"));
        assertFalse(monitor.contains("orma"));
        assertFalse(monitor.contains("selectFromFriendList"));
    }

    // ------------------------------------------------------------------ P1: economy mode of the tox loop

    @Test
    public void the_loop_takes_its_sleep_from_the_pacer_and_sleeps_where_a_wake_can_cut_it()
    {
        final String service = bare(code("trifa/TrifaToxService.java"));
        final String take = "tox_iteration_interval_ms=PowerSignals.iterate_sleep_ms();";
        assertEquals(1, count(service, take));
        assertEquals(1, count(service, "else{PowerSignals.sleeper.sleep(tox_iteration_interval_ms);}"));
        assertFalse(service.contains("Thread.sleep(tox_iteration_interval_ms)"));
        assertFalse(service.contains("needs_fast_group_iterate"));
        // taken at the end of a tick, after its passes, where the interval was chosen before
        assertTrue(service.indexOf(take) > service.indexOf("tox_thread_tasks.drain();ConnectionHealthMonitor.tick();"));
        assertTrue(service.indexOf(take) < service.indexOf("send_or_resend_pending_messages();}"));
    }

    @Test
    public void a_packet_of_a_group_file_that_went_reaches_the_pacer()
    {
        final String transfer = code("trifa/NgcGroupFileTransfer.java");
        assertTrue(bare(body(transfer, "static void spendPace("))
                       .startsWith("lastPacketSentMs=System.currentTimeMillis();"));
        assertEquals("finallongsent=lastPacketSentMs;return(sent>0L)?sent:-1L;",
                     bare(body(transfer, "static long lastPacketSentAtMs()")));
        final String signals = bare(body(code("trifa/PowerSignals.java"), "static long iterate_sleep_ms()"));
        assertTrue(signals.contains("f.sinceGroupFileSentMs=since(NgcGroupFileTransfer.lastPacketSentAtMs(),now);"));
    }

    @Test
    public void the_pacer_is_told_what_the_loop_used_to_look_at()
    {
        final String signals = bare(body(code("trifa/PowerSignals.java"), "static long iterate_sleep_ms()"));
        assertTrue(signals.contains("f.groupAudio=Callstate.audio_group_active||Callstate.audio_ngc_group_active;"));
        assertTrue(signals.contains("f.callActive=(Callstate.state!=0)||f.groupAudio;"));
        assertTrue(signals.contains("f.fastGroups=HelperGroup.needs_fast_group_iterate();"));
        assertTrue(signals.contains("f.sinceOutgoingFileMs=since(global_last_activity_outgoung_ft_ts,now);"));
        assertTrue(signals.contains("f.sinceIncomingFileMs=since(global_last_activity_incoming_ft_ts,now);"));
        assertTrue(signals.contains("f.sinceGroupFileSentMs=since(NgcGroupFileTransfer.lastPacketSentAtMs(),now);"));
        assertTrue(signals.contains("f.sending=now<TrifaToxService.outbox_gate.sendingUntilMs();"));
        assertTrue(signals.contains("f.messagesWritten=writes!=seen_direct_message_writes;"
                                    + "seen_direct_message_writes=writes;"));
        assertTrue(signals.contains("finallongwrites=OrmaDatabase.direct_message_writes.get();"));
        assertTrue(signals.contains("f.toxIntervalMs=Math.max(TOX_MIN_NORMAL_ITERATE_DELTA_MS,"
                                    + "MainActivity.tox_iteration_interval());"));
        assertTrue(signals.endsWith("returnpacer.sleepMs(f,SystemClock.elapsedRealtime());"));
    }

    @Test
    public void a_push_a_call_a_network_change_and_a_reconnect_asked_for_wake_the_loop()
    {
        final String service = code("trifa/TrifaToxService.java");
        assertTrue(bare(body(service, "static void on_push_wake()"))
                           .startsWith("PowerSignals.wake(IteratePacer.Wake.PUSH);"));
        assertTrue(bare(body(service, "static void requestManualReconnect()"))
                           .contains("PowerSignals.wake(IteratePacer.Wake.USER);"));
        assertTrue(bare(body(code("trifa/MainActivity.java"), "static void android_toxav_callback_call_cb_method("))
                           .contains("return;}PowerSignals.wake(IteratePacer.Wake.CALL);"));
        final String network = bare(body(code("trifa/NetworkConnectivityMonitor.java"),
                                         "private void handleNetworkEvent("));
        final int wake = network.indexOf("if(!meaningfulChange&&!cameBackOnline){return;}"
                                         + "PowerSignals.wake(IteratePacer.Wake.NETWORK);");
        assertTrue(wake >= 0);
        // before the skip of a rebootstrap too soon: the loop wakes even when the bootstrap does not
        assertTrue(wake < network.indexOf("\"rebootstrap_skip\""));
    }

    @Test
    public void the_screen_our_screens_and_the_switch_reach_the_pacer()
    {
        assertTrue(bare(body(code("trifa/MainApplication.java"), "public void onCreate()"))
                           .contains("AirBand.register(this);PowerSignals.register(this);"));
        final String signals = code("trifa/PowerSignals.java");
        final String register = bare(body(signals, "static void register("));
        assertTrue(register.contains("pacer.setEnabled(PreferenceManager.getDefaultSharedPreferences(app)"
                                     + ".getBoolean(PREF_ECONOMY_LOOP,true));"));
        assertTrue(register.contains("pacer.setScreenOn(power.isInteractive(),SystemClock.elapsedRealtime());"));
        assertTrue(register.contains("newIntentFilter(Intent.ACTION_SCREEN_ON);filter.addAction(Intent.ACTION_SCREEN_OFF);"));
        assertTrue(register.contains("pacer.setScreenOn(on,SystemClock.elapsedRealtime());if(on){sleeper.wake();}"));
        assertTrue(register.contains("if(started++==0){pacer.setUiVisible(true,SystemClock.elapsedRealtime());"
                                     + "sleeper.wake();}"));
        assertTrue(register.contains("if(started==0){pacer.setUiVisible(false,SystemClock.elapsedRealtime());}"));
        assertTrue(bare(body(signals, "static void wake("))
                           .equals("pacer.wake(why,SystemClock.elapsedRealtime());sleeper.wake();"));

        assertTrue(bare(code("trifa/NetworkDiagnosticsActivity.java")).contains(
                "refresh.setOnLongClickListener(v->{PowerSignals.toggle_economy_loop(this);refreshContent();returntrue;});"));
        assertTrue(bare(body(code("trifa/NetworkDiagnosticsCollector.java"), "static synchronized String collect("))
                           .contains("sb.append(PowerSignals.describe()).append('\\n');"));
        final String toggle = bare(body(signals, "static boolean toggle_economy_loop("));
        assertTrue(toggle.contains(".putBoolean(PREF_ECONOMY_LOOP,on).apply();pacer.setEnabled(on);"));
    }

    @Test
    public void the_pacer_knows_when_the_chat_list_is_alone_on_the_screen()
    {
        // PWR-01 (inbox #87): the economy pace on the list alone, never with a chat or another screen of ours started;
        // the decisions are tested in IteratePacerTest
        final String signals = code("trifa/PowerSignals.java");
        final String started = bare(body(signals, "public void onActivityStarted("));
        assertEquals("if(!isTheList(a)){startedBesidesTheList++;}if(started++==0){pacer.setUiVisible(true,"
                     + "SystemClock.elapsedRealtime());sleeper.wake();}onlyTheListChanged();", started);
        final String stopped = bare(body(signals, "public void onActivityStopped("));
        assertEquals("if(!isTheList(a)){startedBesidesTheList=Math.max(0,startedBesidesTheList-1);}"
                     + "started=Math.max(0,started-1);if(started==0){pacer.setUiVisible(false,"
                     + "SystemClock.elapsedRealtime());}onlyTheListChanged();", stopped);
        assertEquals("returnainstanceofMainActivity;", bare(body(signals, "static boolean isTheList(")));
        assertEquals("finalbooleanonly=(started>0)&&(startedBesidesTheList==0);"
                     + "pacer.setOnlyTheList(only,SystemClock.elapsedRealtime());"
                     + "if(onlyTheList&&!only){sleeper.wake();}onlyTheList=only;",
                     bare(body(signals, "private static void onlyTheListChanged()")));
        // every chat opens in a screen of its own, so a chat started is never the list
        assertTrue(bare(code("trifa/MessageListActivity.java")).contains("publicclassMessageListActivityextends"));
        assertFalse(bare(code("trifa/MessageListActivity.java")).contains("extendsMainActivity"));
        assertFalse(bare(code("trifa/GroupMessageListActivity.java")).contains("extendsMainActivity"));
    }

    @Test
    public void only_a_group_with_trouble_asks_for_the_fast_loop_and_the_maintenance_pass_tells_which()
    {
        final String group = code("trifa/HelperGroup.java");
        final String fast = bare(body(group, "static boolean needs_fast_group_iterate()"));
        assertEquals("if(!is_tox_started){returnfalse;}returngroup_dht_nudge_watched()||"
                     + "fast_group_iterate.needsFast(SystemClock.elapsedRealtime());", fast);
        final String pass = bare(group.substring(group.indexOf("static void maintain_all_groups()")));
        assertTrue(pass.contains("return;}fast_group_iterate.startPass();try{"));
        assertTrue(pass.contains("fast_group_iterate.observe(group_identifier,conn==TRIFAGlobals"
                                 + ".TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value,"
                                 + "peer_count,is_public,is_group_mesh_degraded(group_identifier),"
                                 + "SystemClock.elapsedRealtime());"));
        // every group of the pass, private and public, before the split
        assertTrue(pass.indexOf("fast_group_iterate.observe(") < pass.indexOf("if(!is_public){"));
        assertTrue(pass.contains("Log.w(TAG,\"maintain_all_groups:EE:\"+e.getMessage());}"
                                 + "finally{fast_group_iterate.endPass();}}"));
    }

    @Test
    public void messages_with_friends_hold_full_mode_and_group_messages_only_by_the_rule()
    {
        // every write of Message (and of raw SQL) counts; a write of GroupMessage does not
        final String message = code("sorm/Message.java");
        assertTrue(bare(body(message, "public long insert()")).contains(
                "OrmaDatabase.message_writes.incrementAndGet();OrmaDatabase.direct_message_writes.incrementAndGet();"));
        assertTrue(bare(body(message, "public void execute()")).contains(
                "OrmaDatabase.message_writes.incrementAndGet();OrmaDatabase.direct_message_writes.incrementAndGet();"));
        assertFalse(code("sorm/GroupMessage.java").contains("direct_message_writes"));
        assertTrue(bare(body(code("sorm/OrmaDatabase.java"), "public static void run_multi_sql(")).contains(
                "message_writes.incrementAndGet();direct_message_writes.incrementAndGet();"));

        // an incoming group message: a private group, addressed to us, or a reply to ours
        final String group = bare(body(code("trifa/HelperGroup.java"),
                                       "static void android_tox_callback_group_message_cb_method_wrapper("));
        final String hold = "if(IteratePacer.groupMessageHolds(MainActivity.tox_group_get_privacy_state(group_number)"
                            + "!=ToxVars.TOX_GROUP_PRIVACY_STATE.TOX_GROUP_PRIVACY_STATE_PUBLIC.value,"
                            + "is_private_message||self_mentioned,"
                            + "MessageReplyHelper.repliesTo(message_,self_pubkey_for_echo)))"
                            + "{PowerSignals.wake(IteratePacer.Wake.GROUP_MESSAGE);}";
        assertEquals(1, count(group, hold));
        assertTrue(group.indexOf("finalbooleanself_mentioned=GroupMentionHelper.isSelfMentioned(message_,group_id);")
                   < group.indexOf(hold));
        // after the drops: our own echo, an empty text, a group with no row
        assertTrue(group.indexOf(hold) > group.indexOf("on_group_message_received_from_peer(group_id,group_number,"
                                                       + "peer_pubkey);"));
        assertEquals(1, count(code("trifa/HelperGroup.java"), "PowerSignals.wake("));

        // an incoming text from a friend, by either callback: full mode from the tick that reads it (PWR-01)
        final String main = code("trifa/MainActivity.java");
        for (final String callback : new String[]{"static void android_tox_callback_friend_message_cb_method(",
                                                  "static void android_tox_callback_friend_message_v2_cb_method("})
        {
            assertTrue(callback, bare(body(main, callback)).contains(
                    "global_last_activity_for_battery_savings_ts=System.currentTimeMillis();"
                    + "PowerSignals.wake(IteratePacer.Wake.MESSAGE);"));
        }
        assertEquals(2, count(main, "PowerSignals.wake(IteratePacer.Wake.MESSAGE);"));
    }

    // ------------------------------------------------------------------ helpers

    /** The constants the source states, read from the source: HelperGroup itself needs toxcore to load. */
    private static final class HelperGroupConstants
    {
        static final long GROUP_MAINTENANCE_INTERVAL_MS = longConstant(code("trifa/HelperGroup.java"),
                                                                       "GROUP_MAINTENANCE_INTERVAL_MS");
    }

    static long longConstant(final String source, final String name)
    {
        final java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                "static final long " + name + "\\s*=\\s*([0-9_]+)L\\s*;").matcher(source);
        assertTrue(name, m.find());
        return Long.parseLong(m.group(1).replace("_", ""));
    }

    static String code(final String name)
    {
        try
        {
            return AntispamOnRequestTest.code(new String(Files.readAllBytes(new File(JAVA + name).toPath()),
                                                         StandardCharsets.UTF_8));
        }
        catch (IOException e)
        {
            throw new AssertionError(name + ": " + e.getMessage());
        }
    }

    static String bare(final String text)
    {
        return text.replaceAll("\\s+", "");
    }

    static int count(final String text, final String what)
    {
        int n = 0;
        for (int at = text.indexOf(what); at >= 0; at = text.indexOf(what, at + what.length()))
        {
            n++;
        }
        return n;
    }

    static String body(final String text, final String head)
    {
        final int at = text.indexOf(head);
        assertTrue(head + " not found", at >= 0);
        final int open = text.indexOf('{', at);
        int depth = 0;
        for (int i = open; i < text.length(); i++)
        {
            final char c = text.charAt(i);
            if (c == '{')
            {
                depth++;
            }
            else if (c == '}')
            {
                depth--;
                if (depth == 0)
                {
                    return text.substring(open + 1, i);
                }
            }
        }
        throw new AssertionError("unbalanced braces after " + head);
    }
}
