package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (29.11.2026, inbox #70): where packet 162 and the invite list's "already in the group" are wired into the
 * app (DESIGN-group-invite-members.md), pinned on the sources. Each is a line a merge resolved the easy way would
 * drop with every other test still passing: the invite list would offer members of the group again.
 */
public class GroupInviteMembersWiringTest
{
    private static final String TRIFA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";

    @Test
    public void packet_162_is_registered_and_dispatched()
    {
        final String main = read(TRIFA + "MainActivity.java");
        final String register = method(main, "private void register_khandaq_lossless_pktids()");
        // toxcore drops a lossless packet whose id has no callback of its own.
        assertTrue(register.contains(
                "tox_callback_friend_lossless_packet_per_pktid(GroupInviteMembers.PKT_INVITE_MEMBER)"));
        final String dispatch = method(main, "static void android_tox_callback_friend_lossless_packet_cb_method(");
        final int branch = dispatch.indexOf("else if (data[0] == (byte) GroupInviteMembers.PKT_INVITE_MEMBER)");
        assertTrue(branch > 0);
        assertTrue(dispatch.indexOf("GroupInviteMembers.onPacket(friend_number, data, length);", branch) > branch);
    }

    @Test
    public void an_invitation_to_a_group_we_are_in_stays_dropped_and_answers_why_02()
    {
        final String invite = method(read(TRIFA + "MainActivity.java"),
                                     "static void android_tox_callback_group_invite_cb_method(");
        // KHANDAQ (GRP-10): an instance this device never synced is no membership (case i16).
        final int member = invite.indexOf("if (incoming_id != null && HelperGroup.is_member(incoming_id)"
                                          + " && HelperGroup.group_synced(incoming_id))");
        assertTrue(member > 0);
        final int answer = invite.indexOf("GroupInviteMembers.alreadyIn(friend_number, incoming_id);", member);
        assertTrue(answer > member);
        // Only to the friend the invitation came from, and the invitation is still dropped right after.
        final int dropped = invite.indexOf("return;", member);
        assertTrue(dropped > answer);
        assertEquals(invite.indexOf("GroupInviteMembers."), answer);
    }

    @Test
    public void an_invitation_we_took_answers_why_01_to_its_sender()
    {
        final String join = method(read(TRIFA + "MainActivity.java"), "static String join_group_invite(long friend_number,");
        final int accepted = join.indexOf("tox_group_invite_accept(");
        assertTrue(accepted > 0);
        final int added = join.indexOf("HelperGroup.add_group_wrapper(friend_number, new_group_num, group_identifier, 0);",
                                       accepted);
        assertTrue(added > accepted);
        final int answer = join.indexOf("GroupInviteMembers.joined(friend_number, group_identifier);", added);
        assertTrue(answer > added);
        // Once: card Join and the friend-assisted join both come through this one success branch.
        assertEquals(join.lastIndexOf("GroupInviteMembers.joined("), answer);
    }

    @Test
    public void an_invitation_that_went_is_marked_for_a_why_02_to_say_so()
    {
        final String group = read(TRIFA + "HelperGroup.java");
        final String invite = method(group, "static boolean invite_friend_to_group(@NonNull String group_identifier, "
                                            + "@NonNull String friend_public_key,");
        final int went = invite.indexOf("if (res == 1)");
        assertTrue(went > 0);
        assertTrue(invite.indexOf("GroupInviteMembers.invited(group_identifier, friend_public_key);", went) > went);
        final String retry = method(group, "static void retry_pending_manual_group_invites(");
        final int sent = retry.indexOf("if (outcome == GroupPendingInvites.Outcome.SENT)");
        assertTrue(sent > 0);
        assertTrue(retry.indexOf("GroupInviteMembers.invited(group_identifier, friend_public_key);", sent) > sent);
    }

    @Test
    public void what_is_kept_goes_with_the_group_and_with_the_contact()
    {
        final String group = read(TRIFA + "HelperGroup.java");
        assertTrue(method(group, "static void set_group_group_we_left(String group_identifier)")
                           .contains("GroupInviteMembers.forgetGroup(group_identifier);"));
        assertTrue(method(group, "static void delete_group(final String group_identifier)")
                           .contains("GroupInviteMembers.forgetGroup(group_identifier);"));
        assertTrue(method(read(TRIFA + "HelperFriend.java"), "static void delete_friend(final String friend_pubkey)")
                           .contains("GroupInviteMembers.forgetContact(friend_pubkey);"));
        // The waiting invitation a packet drops is dropped and saved as the rest of them are.
        final String forget = method(group, "static void forget_manual_group_invite(");
        assertTrue(forget.contains("GroupPendingInvites.remove(friend_public_key, group_identifier)"));
        assertTrue(forget.contains("save_pending_manual_group_invites();"));
    }

    @Test
    public void the_invite_list_reads_who_is_in_the_group_and_does_not_let_them_be_chosen()
    {
        final String list = read(TRIFA + "FriendSelectSingleActivity.java");
        assertTrue(list.contains("invite_group_id = exclude_group_id;"));
        final String resume = method(list, "protected void onResume()");
        assertTrue(resume.contains("read_group_members();"));
        assertTrue(method(list, "private void read_group_members()")
                           .contains("GroupInviteMembers.contactsInGroup(group_id)"));
        final String show = method(list, "private void show_group_members(");
        assertTrue(show.contains("arrange_rows(rows_as_read, in_group)"));
        assertTrue(show.contains("getListView().setVisibility(View.VISIBLE);"));
        // Hidden until then, so that nobody in the group can be chosen before it is known.
        assertTrue(list.contains("lv.setVisibility(View.INVISIBLE);"));
        final int click = list.indexOf("public void onItemClick(AdapterView<?> parent, View view, int position, long id)");
        assertTrue(click > 0);
        final int guard = list.indexOf(".already_member)", click);
        assertTrue(guard > click);
        assertTrue(list.indexOf("setResult(RESULT_OK, data);", click) > guard);

        final String adapter = read(TRIFA + "FriendSelectSingleAdapter.java");
        assertTrue(method(adapter, "public boolean isEnabled(final int position)").contains("already_member"));
        assertTrue(adapter.contains("textViewStatus.setText(R.string.air_invite_already_member);"));

        // A packet, or a change of the group's members, reads an open list again.
        assertTrue(method(read(TRIFA + "HelperGroup.java"), "static void on_group_members_changed(")
                           .contains("FriendSelectSingleActivity.group_members_changed(key);"));
        assertTrue(read(TRIFA + "GroupInviteMembers.java")
                           .contains("FriendSelectSingleActivity.group_members_changed(groupId);"));
    }

    @Test
    public void every_language_with_the_note_has_the_words_too()
    {
        assertWords("values", "«%1$s» is already in the group");
        assertWords("values-ru", "«%1$s» уже в группе");
        assertWords("values-ar", null);
        assertWords("values-zh-rCN", null);
    }

    private static void assertWords(final String folder, final String expected)
    {
        final String strings = read(RES + folder + "/strings_air.xml");
        final String note = "<string name=\"air_invite_already_member\">";
        final String head = "<string name=\"air_invite_already_in_group_format\">";
        final int at = strings.indexOf(head);
        assertTrue(folder, strings.contains(note));
        assertTrue(folder, at > strings.indexOf(note));
        final String words = strings.substring(at + head.length(), strings.indexOf("</string>", at));
        assertTrue(folder + ": " + words, words.contains("%1$s"));
        if (expected != null)
        {
            assertEquals(folder, expected, words);
        }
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
