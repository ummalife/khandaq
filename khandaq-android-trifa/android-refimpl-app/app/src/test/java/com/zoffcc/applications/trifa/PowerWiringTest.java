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
