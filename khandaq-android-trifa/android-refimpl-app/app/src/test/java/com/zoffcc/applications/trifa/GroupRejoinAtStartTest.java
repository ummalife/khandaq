package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (14.12.2026, docs/GROUP-SETTINGS.md section 2, rule 7): a group joined by its ID that had not synced when the
 * app closed is joined again at the next start, once, when our node first connects: which rows are joined again
 * (GroupRejoinAtStart.due), once a tox session (firstFor), and where it is wired into the app, pinned on the sources.
 */
public class GroupRejoinAtStartTest
{
    private static final String TRIFA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String JOINED = "8f2a6c1d0b3e4f5a6b7c8d9e0f1a2b3c4d5e6f708192a3b4c5d6e7f8091a2b3c";
    private static final String OTHER = "1b2c3d4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5c6d7e8f90a";

    private static List<String> due(final GroupRejoinAtStart.Row row, final Set<String> inToxcore,
                                    final Set<String> beingLeft)
    {
        return GroupRejoinAtStart.due(Collections.singletonList(row), inToxcore::contains, beingLeft::contains);
    }

    private static Set<String> none()
    {
        return Collections.emptySet();
    }

    @Test
    public void a_group_joined_by_its_id_that_toxcore_did_not_save_is_joined_again()
    {
        assertEquals(Collections.singletonList(JOINED),
                     due(new GroupRejoinAtStart.Row(JOINED, true, false), none(), none()));
    }

    @Test
    public void a_group_toxcore_loaded_is_not_joined_again()
    {
        assertTrue(due(new GroupRejoinAtStart.Row(JOINED, true, false), Collections.singleton(JOINED), none()).isEmpty());
    }

    @Test
    public void a_group_we_left_is_not_joined_again()
    {
        assertTrue(due(new GroupRejoinAtStart.Row(JOINED, true, true), none(), none()).isEmpty());
    }

    @Test
    public void a_row_that_is_no_membership_is_not_joined_again()
    {
        // A group of a backup that was restored, or one pruned at a start: its row is not active.
        assertTrue(due(new GroupRejoinAtStart.Row(JOINED, false, false), none(), none()).isEmpty());
    }

    @Test
    public void a_group_being_left_is_not_joined_again()
    {
        assertTrue(due(new GroupRejoinAtStart.Row(JOINED, true, false), none(), Collections.singleton(JOINED)).isEmpty());
    }

    @Test
    public void khandaq_community_joins_by_its_own_rules()
    {
        for (final String id : new String[]{KhandaqCommunity.CHAT_ID, KhandaqCommunity.CHAT_ID.toLowerCase(Locale.ROOT)})
        {
            assertTrue(id, due(new GroupRejoinAtStart.Row(id, true, false), none(), none()).isEmpty());
        }
    }

    @Test
    public void every_group_toxcore_did_not_save_is_joined_again_in_the_order_of_its_rows()
    {
        final Set<String> loaded = new HashSet<>(Collections.singletonList(OTHER));
        final List<GroupRejoinAtStart.Row> rows = Arrays.asList(new GroupRejoinAtStart.Row(OTHER, true, false),
                                                                new GroupRejoinAtStart.Row(null, true, false),
                                                                new GroupRejoinAtStart.Row(JOINED, true, false));
        assertEquals(Collections.singletonList(JOINED), GroupRejoinAtStart.due(rows, loaded::contains, id -> false));
    }

    @Test
    public void the_groups_are_joined_again_once_a_session()
    {
        // Sessions only grow (TrifaToxService.tox_session_number); these are far above any other test's.
        assertTrue(GroupRejoinAtStart.firstFor(1_000_001));
        assertFalse(GroupRejoinAtStart.firstFor(1_000_001));
        assertFalse(GroupRejoinAtStart.firstFor(1_000_001));
        assertTrue(GroupRejoinAtStart.firstFor(1_000_002));
        assertFalse(GroupRejoinAtStart.firstFor(1_000_002));
    }

    @Test
    public void our_node_connected_after_a_start_joins_them_again()
    {
        final String main = read(TRIFA + "MainActivity.java");
        final String status = method(main, "static void android_tox_callback_self_connection_status_cb_method(int a_TOX_CONNECTION)");
        // Where the node goes from none to connected, beside Khandaq Community's own join.
        final int online = status.indexOf("CommunityAutoJoin.onNodeConnected();");
        final int rejoin = status.indexOf("GroupRejoinAtStart.onNodeConnected();");
        assertTrue(online > 0 && rejoin > online);
        final int block = status.lastIndexOf(
                "if ((connection_status_prev == TOX_CONNECTION_NONE.value) && (a_TOX_CONNECTION != TOX_CONNECTION_NONE.value))",
                online);
        assertTrue(block > 0 && status.indexOf("}", online) > rejoin);
    }

    @Test
    public void a_group_is_joined_again_as_its_chat_joins_it_with_the_password_kept()
    {
        final String rejoin = read(TRIFA + "GroupRejoinAtStart.java");
        final String join = method(rejoin, "private static void joinAgain(final int session)");
        // Not a stand-in identity's, nor another session's; the rows as the database has them; each by the join a chat
        // of a group toxcore does not hold makes (with the password kept by section 2, rule 6).
        assertTrue(join.contains("|| MainActivity.identity_load_blocked)"));
        assertTrue(join.contains("TrifaToxService.orma.selectFromGroupDB().toList()"));
        assertTrue(join.contains("rows.add(new Row(g.group_identifier, g.group_active, g.group_we_left));"));
        assertTrue(join.contains("due(rows, id -> HelperGroup.tox_group_by_groupid__wrapper(id) >= 0,\n"
                                 + "                                     GroupPendingLeaves::holdsChatId);"));
        final int session = join.indexOf("if (!CommunityAutoJoin.sessionGoesOn(session))", join.indexOf("for (final String id : ids)"));
        assertTrue(session > 0 && session < join.indexOf("HelperGroup.ensure_group_in_tox(id)"));
        // Nothing asks the friends for an invitation: such a row keeps no privacy before it synced (184).
        assertFalse(rejoin.contains("send_group_invite_request"));
        final String helper = read(TRIFA + "HelperGroup.java");
        assertTrue(method(helper, "static long ensure_group_in_tox(@NonNull String group_identifier)")
                           .contains("GroupPasswordJoin.heldFor(group_identifier));"));
    }

    private static String method(final String source, final String signature)
    {
        final int start = source.indexOf(signature);
        assertTrue(signature, start >= 0);
        final int end = source.indexOf("\n    }\n", start);
        assertTrue(signature, end > start);
        return source.substring(start, end);
    }

    private static String read(final String path)
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + path);
            if (f.isFile())
            {
                try
                {
                    return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
                }
                catch (IOException e)
                {
                    throw new AssertionError(path + ": " + e);
                }
            }
        }
        throw new AssertionError(path + " not found from " + new File("").getAbsolutePath());
    }
}
