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
 * GroupStateCacheTest and MaintenanceScheduleTest.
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
                {"last_resend_pending_messages4_ms", "resend_push_for_v3_messages();"},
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
        // the contacts' online hours are another table and keep their own pace
        assertTrue(passes.indexOf("AirContactMarks.tick();") > check);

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
        assertTrue(check.contains("orma.selectFromMessage().directionEq(1).TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_TYPE_TEXT"
                                  + ".value).readEq(false).toList()"));
        assertTrue(check.contains("OutboxPollGate.judge(now,PREF__use_push_service,PUSH_WAKE_BACKOFF_MS,texts,files,"
                                  + "HelperGroup.outbox_group_work_pending());"));
        assertTrue(check.contains("outbox_gate.checked(now,before,outbox_sequence(),verdict);"));
        assertTrue(check.contains("outbox_gate.checkFailed();"));
        // every text pass reads only outgoing texts not read yet, so the check's rows hold all of theirs
        for (final String pass : new String[]{"static void resend_push_for_v3_messages()",
                                              "static void resend_v3_messages(final String friend_pubkey)",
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
        assertTrue(watchdog.contains("orma.selectFromMessage().directionEq(1).TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_TYPE_TEXT"
                                     + ".value).readEq(false)."));
    }

    @Test
    public void group_work_is_read_as_the_watchdog_reads_it()
    {
        final String group = bare(body(code("trifa/HelperGroup.java"), "static boolean outbox_group_work_pending()"));
        final String watchdog = bare(code("trifa/MessageDeliveryWatchdog.java"));
        final String waiting = "orma.selectFromGroupMessage().directionEq(1).message_id_toxEq(";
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
