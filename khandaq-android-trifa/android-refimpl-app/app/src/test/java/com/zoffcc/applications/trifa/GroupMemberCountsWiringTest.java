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
 * KHANDAQ (inbox #105): where the numbers and the list of a group's members come from, pinned on the sources with their
 * comments left out. The rule itself is GroupMemberCountsTest's; these are the lines that feed it and show it.
 */
public class GroupMemberCountsWiringTest
{
    @Test
    public void the_header_the_hint_and_the_dossier_take_their_numbers_from_the_rule() throws Exception
    {
        final String panel = code("AirGroupPanel.java");
        final String read = bare(body(panel, "static Snapshot read(final String groupId)"));
        assertTrue(read.contains("read=HelperGroup.read_members_for_counts(groupId);"));
        assertTrue(read.contains("(display.listed?live:known).add(member);"));
        // KHANDAQ (UX-1, NET-01): the group's privacy by toxcore's own word; its presence only while our node is online.
        assertTrue(read.contains("GroupMemberCounts.of(AirGroupModel.privacyToShow(toxPrivacy,connected,"
                                 + "HelperGroup.stored_group_privacy(groupId)),presenceKnown,"));
        assertTrue(read.contains("self,live,known,read.gone,read.own_previous,read.peer_count);"));
        // Not toxcore's saved peers, and the role of a member it does not list comes with the member's row.
        assertFalse(read.contains("count_authoritative_group_members("));
        assertFalse(read.contains("collect_group_members_for_display("));
        assertTrue(read.contains("display.listed?roleOf(groupId,groupNum,display.pubkey,connected)"
                                 + ":display.stored_role;"));

        final String dossier = code("AirGroupDossierActivity.java");
        final String members = bare(body(dossier, "private void showMembers()"));
        // Of them, the rows the list shows (GRP-31, docs/GROUP-HIDDEN-LIST.md rule 18).
        assertTrue(members.contains("listedMembers(s.group,AirGroupModel.filtered(s.group.counts.current,words));"));
        assertTrue(members.contains("listedMembers(s.group,AirGroupModel.filtered(s.group.counts.old,words));"));
        assertTrue(members.contains("finalStringheading=membersTitle(this,s.group,members.size(),writes);"
                                    + "setText(membersHeading,heading);"));
        assertTrue(bare(body(dossier, "static String membersTitle(")).contains(
                "context.getString(R.string.air_group_members_seen_format,count)"));
        assertTrue(members.contains("note=noteText(this,s.group);"));
        // The old ones under a heading of their own, which is there only with somebody under it.
        assertTrue(bare(body(dossier, "private void buildMembers()")).contains(
                "oldSection=AirScreenKit.addSection(members,getString(R.string.air_group_members_old),null,"
                + "oldRows.plate);"));
        // Each part has rows of its own (AirMemberRows), so a member that moves between the parts goes from one plate
        // to the other.
        assertTrue(members.contains("currentRows.show(memberLines(s,current),now);"
                                    + "currentRows.plate.setVisibility(current.isEmpty()?View.GONE:View.VISIBLE);"
                                    + "oldRows.show(memberLines(s,old),now);"
                                    + "oldSection.setVisibility(old.isEmpty()?View.GONE:View.VISIBLE);"));
    }

    @Test
    public void toxcores_saved_peers_take_nobody_out_of_the_numbers() throws Exception
    {
        final String group = code("HelperGroup.java");
        final String append = bare(body(group, "private static void append_group_peers_from_db("));
        assertTrue(append.contains("read!=null?null:get_saved_peer_roster_cached(group_identifier,group_num);"));
        assertTrue(append.contains("own_previous.contains(key)||(read!=null&&read.gone.contains(key))"));
        // The other lists read as before.
        assertTrue(bare(body(group, "static List<GroupMemberDisplay> collect_group_members_for_display("))
                           .contains("returncollect_group_members(group_identifier,null);"));
    }

    /** What GroupDeparturesTest plays. */
    @Test
    public void a_key_that_is_gone_is_back_on_a_join_a_live_text_and_in_toxcores_list() throws Exception
    {
        final String group = code("HelperGroup.java");
        final String join = bare(body(group, "static void record_group_peer_on_join("));
        assertTrue(join.contains("GroupPeerKeys.forgetLeaveNotice(group_identifier,group_peer_pubkey);"
                                 + "GroupPeerKeys.forgetRemoved(group_identifier,group_peer_pubkey);"
                                 + "clear_group_peer_departed(group_identifier,group_peer_pubkey);"));

        final String text = bare(body(group, "static void on_group_message_received_from_peer("));
        assertTrue(text.contains("if(end_group_departure(group_identifier,peer_pubkey,departed->departed.liveText("
                                 + "peer_pubkey,System.currentTimeMillis())))"
                                 + "{GroupPeerKeys.forgetLeaveNotice(group_identifier,peer_pubkey);"
                                 + "GroupPeerKeys.forgetRemoved(group_identifier,peer_pubkey);"
                                 + "on_group_member_back(group_identifier,group_number);}"));

        // What waits for an exit is asked before the list is read, and the mark ends before the row is written.
        final String sync = bare(body(group, "static void sync_group_peers_from_tox_to_db("));
        final int asked = sync.indexOf("waiting=GroupPeerKeys.goneKeys(group_identifier,listed_at_ms);");
        final int listed = sync.indexOf("end_group_departure(group_identifier,pubkey,departed->departed.listed("
                                        + "pubkey,waiting.contains(key),listed_at_ms,System.currentTimeMillis()));");
        assertTrue(asked >= 0 && asked < sync.indexOf("tox_group_get_peerlist(group_number)"));
        assertTrue(listed >= 0 && listed < sync.indexOf("ensure_group_peer_recorded("));
    }

    @Test
    public void the_list_of_groups_counts_as_before() throws Exception
    {
        assertTrue(bare(code("AirRepository.java")).contains(
                "online=(int)Math.max(0L,HelperGroup.count_authoritative_group_members(groupId)[0]-1L);"));
    }

    @Test
    public void the_privacy_comes_without_a_read_of_the_database_per_event() throws Exception
    {
        assertTrue(bare(body(code("HelperGroup.java"), "static int stored_group_privacy("))
                           .contains("returngroup_state(group_identifier).privacy;"));
    }

    @Test
    public void the_contacts_are_read_for_the_name_of_a_test_peer_only() throws Exception
    {
        final String filter = bare(body(code("HelperGroup.java"), "static boolean is_likely_automated_test_peer("));
        // KHANDAQ (GRP-11): the contact the group exchange links to the member, never the friend list.
        assertEquals("returnis_automated_test_name(name)"
                     + "&&GroupMemberCounts.isTestClient(name,false,"
                     + "GroupContactExchange.contactOfMember(group_identifier,pubkey)!=null);", filter);
    }

    private static String code(final String name) throws IOException
    {
        return AntispamOnRequestTest.code(source(name));
    }

    private static String bare(final String text)
    {
        return text.replaceAll("\\s+", "");
    }

    private static String body(final String text, final String head)
    {
        final int at = text.indexOf(head);
        assertTrue(head + " not found", at >= 0);
        final int open = text.indexOf('{', at);
        assertTrue("no opening brace", open >= 0);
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
        throw new AssertionError("unbalanced braces");
    }

    private static String source(final String name) throws IOException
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
}
