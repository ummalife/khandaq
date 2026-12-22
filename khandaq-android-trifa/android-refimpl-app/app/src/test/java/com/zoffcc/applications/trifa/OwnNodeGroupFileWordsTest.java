package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (UX-1, NET-01, head-and-field "Our own node is off or connecting"): ours into a group that waits for our own
 * node says so, in transit, in the words of the line under the field ("Waits in transit: this phone has no network.
 * It will go on its own", or "the app is connecting"), as the desktop says it (FileNote::WaitsOwnNode). It said "Goes
 * when the group is online", though nothing is known of the members while our node is not online. Its row follows our
 * node: the rows of the files that wait are drawn again when HelperGroup.observe_own_node sees it change.
 *
 * <p>The words themselves, in every language the app ships, are AirOwnNodeHintTest's. The entry needs an inflated row,
 * which the unit tests have no resources for, so its wiring is read from the sources, as the other audit tests do.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class OwnNodeGroupFileWordsTest
{
    @Test
    public void ours_into_a_group_says_it_waits_in_transit_for_our_own_node_while_it_is_not_online()
    {
        assertEquals(R.string.air_compose_hint_self_offline,
                     AirFileEntry.groupWaitNote(true, false, AirModel.NetworkState.OFFLINE));
        assertEquals(R.string.air_compose_hint_self_connecting,
                     AirFileEntry.groupWaitNote(true, false, AirModel.NetworkState.CONNECTING));
        assertEquals(R.string.air_compose_hint_self_connecting,
                     AirFileEntry.groupWaitNote(true, false, AirModel.NetworkState.RESTRICTED));
        // Our node online: ours waits for the group, as before.
        assertEquals(R.string.air_file_waits_group,
                     AirFileEntry.groupWaitNote(true, false, AirModel.NetworkState.DIRECT));
        assertEquals(R.string.air_file_waits_group,
                     AirFileEntry.groupWaitNote(true, false, AirModel.NetworkState.RELAY));
        // Theirs waits for its sender, whatever our node.
        for (final AirModel.NetworkState state : AirModel.NetworkState.values())
        {
            assertEquals(state.name(), R.string.file_transfer_sender_offline,
                         AirFileEntry.groupWaitNote(false, false, state));
            // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6, rule 8): of a sender whose presence shows
            // approximately nothing says that they are offline: it waits for the connection.
            assertEquals(state.name(), R.string.air_file_waits_connection,
                         AirFileEntry.groupWaitNote(false, true, state));
        }
        // Ours is ours: nobody's presence is in its words.
        assertEquals(R.string.air_file_waits_group,
                     AirFileEntry.groupWaitNote(true, true, AirModel.NetworkState.DIRECT));
    }

    @Test
    public void the_entry_of_a_group_s_file_reads_our_own_node_as_it_is_now() throws Exception
    {
        final String entry = code("AirFileEntry.java");
        final String apply = between(entry, "static void applyGroupState(", "case TRANSFERRING:");
        final String pending = apply.substring(apply.indexOf("case PENDING:"));
        assertTrue(pending.contains(
                "e.note = context.getString(groupWaitNote(outgoing, approximate, AirNetworkActivity.stateNow()));"));
        assertTrue(apply.replaceAll("\\s+", "").contains("finalbooleanapproximate=!outgoing&&AirMemberPresence."
                                                         + "approximate(m.group_identifier,m.tox_group_peer_pubkey);"));
        assertFalse(pending.contains("R.string.air_file_waits_group"));
        // The words of our node are the line's under the field, one rule for both.
        final String note = between(entry, "static int groupWaitNote(", "static void applyGroupState(");
        assertTrue(note.contains("AirConversationModel.ComposeHint.ownNode(network)"));
        assertTrue(note.contains("AirChatPanel.ownNodeText(ownNode)"));
    }

    @Test
    public void the_rows_of_the_files_that_wait_follow_our_own_node() throws Exception
    {
        final String helper = code("HelperGroup.java");
        final String observe = between(helper, "static void observe_own_node()",
                                       "static void observe_own_node(final int");
        final int state = observe.indexOf("final AirModel.NetworkState state = AirNetworkActivity.stateNow();");
        final int changed = observe.indexOf("if (state != own_node_state_shown)");
        assertTrue(state >= 0);
        assertTrue(changed > state);
        assertTrue(observe.indexOf("own_node_state_shown = state;", changed) > changed);
        assertTrue(observe.indexOf("NgcGroupFileTransfer.refreshWaitingRows();", changed) > changed);

        final String ngc = code("NgcGroupFileTransfer.java");
        final String refresh = between(ngc, "static void refreshWaitingRows()", "static boolean isOutgoingWaiting(");
        assertTrue(refresh.contains("for (final NgcOutgoingFileWaits.File f : WAITS.files())"));
        assertTrue(refresh.contains("HelperGroup.refresh_group_file_row(f.groupId, f.msgIdHash);"));
    }

    @Test
    public void every_file_that_waits_is_listed_once_in_its_order()
    {
        final NgcOutgoingFileWaits waits = new NgcOutgoingFileWaits();
        waits.add("AA11", "F1");
        waits.add("bb22", "f2");
        waits.add("aa11", "f3");
        waits.add("AA11", "f1");
        final List<NgcOutgoingFileWaits.File> files = waits.files();
        final List<String> keys = new ArrayList<>();
        for (final NgcOutgoingFileWaits.File f : files)
        {
            keys.add(f.groupId + "|" + f.msgIdHash);
        }
        assertEquals(Arrays.asList("aa11|f1", "bb22|f2", "aa11|f3"), keys);
        // A copy: what goes meanwhile changes nothing of it.
        waits.remove("aa11", "f1");
        assertEquals(3, files.size());
        assertEquals(2, waits.files().size());
    }

    private static String code(final String name) throws java.io.IOException
    {
        return AntispamOnRequestTest.code(new String(Files.readAllBytes(
                new File("src/main/java/com/zoffcc/applications/trifa/" + name).toPath()), StandardCharsets.UTF_8));
    }

    private static String between(final String source, final String from, final String to)
    {
        final int start = source.indexOf(from);
        assertTrue(from, start >= 0);
        final int stop = source.indexOf(to, start + from.length());
        assertTrue(to, stop > start);
        return source.substring(start, stop);
    }
}
