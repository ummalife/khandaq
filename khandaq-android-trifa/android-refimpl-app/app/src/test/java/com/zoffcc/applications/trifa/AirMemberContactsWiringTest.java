package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox #81): where the contact behind a member shows, pinned on the sources with their comments left out:
 * the photo on every member tile that a screen draws, never asked of the database by a row, and kept no longer than
 * the exchange, the contact and their photo are what they were; and the open conversation's "online in «group»",
 * read off the main thread.
 */
public class AirMemberContactsWiringTest
{
    @Test
    public void every_member_tile_asks_the_kept_links_and_never_the_database() throws Exception
    {
        // The feed: the author's tile of a text and of a file, again when the links come in.
        final String transcript = code("AirTranscript.java");
        final String bind = bare(body(transcript, "static void bindAuthorTile("));
        assertTrue(bind.indexOf("bindAuthorPhoto(tile,m);") > bind.indexOf("tile.bind("));
        final String photo = bare(body(transcript, "static void bindAuthorPhoto("));
        assertTrue(photo.contains("ChatBubbleUiHelper.show_member_photo(tile,model.plain?null"
                                  + ":AirMemberContacts.photoOf(m.group_identifier,model.memberKey));"));
        final String adapter = bare(code("GroupMessagelistAdapter.java"));
        assertTrue(adapter.contains("notifyItemRangeChanged(0,getItemCount(),PAYLOAD_MEMBER_PHOTO);"));
        assertTrue(adapter.contains(
                "AirTranscript.bindAuthorPhoto(holder.itemView.findViewById(R.id.air_entry_tile),m);"));
        assertTrue(adapter.contains(
                "AirTranscript.bindAuthorPhoto(holder.itemView.findViewById(R.id.air_file_tile),m);"));

        // The member list and the old side panel; the group's screen reads the links before its first look.
        final String panel = code("AirGroupPanel.java");
        assertTrue(bare(body(panel, "static Snapshot read(final String groupId)")).contains(
                "AirMemberContacts.readNow(groupId);"));
        final String dossier = bare(code("AirGroupDossierActivity.java"));
        assertTrue(dossier.contains("AirMemberContacts.photoOf(groupId,member.publicKey)"));
        // KHANDAQ (PRS-01): the rows of the members are AirMemberRows, kept by key and drawn where they changed.
        assertTrue(bare(code("AirMemberRows.java")).contains(
                "ChatBubbleUiHelper.show_member_photo(tile,line.photo);"));
        assertTrue(bare(code("ConferenceCustomDrawerPeerItem.java")).contains(
                "ChatBubbleUiHelper.fill_drawer_peer_icon(icon,peer_pubkey,peer_display_name,is_self_peer,group_id);"));

        // The kept links are all a row asks: AirMemberContacts reads the database on its own thread only.
        // KHANDAQ (PRS-02): the photo, the contact behind a member and so the presence shown of a member ask one look.
        final String source = code("AirMemberContacts.java");
        final String contacts = bare(body(source, "private static Link linkOf("));
        assertFalse(contacts.contains("SOURCE."));
        assertFalse(contacts.contains("load("));
        assertTrue(contacts.contains("sendForLinks(gid);"));
        for (final String head : new String[]{"static ChatBubbleUiHelper.AvatarMeta photoOf(",
                                              "static String contactOf("})
        {
            final String asked = bare(body(source, head));
            assertTrue(head, asked.contains("linkOf(groupId,memberKey)"));
            assertFalse(head, asked.contains("SOURCE.") || asked.contains("load("));
        }
    }

    @Test
    public void what_is_kept_goes_with_an_exchange_a_removed_contact_a_new_photo_and_a_profile() throws Exception
    {
        // KHANDAQ (SEC-08): a link is kept once its contact confirmed the member (GroupMemberProof).
        assertTrue(bare(body(code("GroupContactExchange.java"), "static synchronized void confirmClaim(")).contains(
                "rows.put(memberSlot(claim.groupId,claim.memberKey),link.toString());"
                + "rows.remove(claimSlot(claim.groupId,claim.memberKey));"
                + "AirMemberContacts.forgetGroup(claim.groupId);AirRepository.requestChatRefresh();"));
        assertTrue(bare(body(code("HelperFriend.java"), "static void delete_friend(final String friend_pubkey)"))
                           .contains("AirMemberContacts.forgetContact(friend_pubkey);"));
        assertTrue(bare(body(code("HelperGeneric.java"), "static void update_display_friend_avatar(")).contains(
                "AirMemberContacts.forgetContact(friend_pubkey);"));
        assertTrue(bare(code("TrifaToxService.java")).contains(
                "AirMemberContacts.forgetAll();tox_session_number.incrementAndGet();"));
    }

    @Test
    public void the_conversation_reads_the_group_it_names_off_the_main_thread() throws Exception
    {
        final String panel = code("AirChatPanel.java");
        // The first read, which the main thread waits for (FirstRead), names no group.
        assertFalse(bare(body(panel, "private static Snapshot read(final Context context")).contains("readGroupSeen("));
        assertTrue(bare(body(panel, "private void readOnWorker()")).contains(
                "next=saved||!look.exists?look:look.seenIn(readGroupSeen(activity,publicKey,look.reach));"));
        final String seen = bare(body(panel, "private static String readGroupSeen("));
        // Nothing is asked of toxcore once the profile closed it, nor while our own node is not online (NET-01).
        assertTrue(seen.startsWith("if(reach.isLive()||reach.kind==AirModel.Reach.Kind.OWN_NODE"
                                   + "||!TrifaToxService.is_tox_started||TrifaToxService.orma==null"
                                   + "||reach.approximate)"));
        assertTrue(seen.contains("GroupContactExchange.membersOfContact(key)"));
        assertTrue(seen.contains("AirConversationModel.inListOrder(groups,sightings);"));
        assertTrue(seen.contains("AirConversationModel.groupSeenIn(reach,inOrder);"));
        // A group whose connection goes tells the open conversation, as one that connects does.
        final String status = bare(body(code("MainActivity.java"),
                                        "static void android_tox_callback_group_connection_status_cb_method("));
        assertTrue(status.contains("update_group_in_groupmessagelist(conn_group_identifier,true);"
                                   + "AirRepository.requestChatRefresh();}"));
    }

    private static String code(final String name) throws java.io.IOException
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

    private static String source(final String name) throws java.io.IOException
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"src/main/java", "app/src/main/java"})
        {
            final java.io.File file = new java.io.File(root, "com/zoffcc/applications/trifa/" + name);
            if (file.isFile())
            {
                return new String(java.nio.file.Files.readAllBytes(file.toPath()),
                                  java.nio.charset.StandardCharsets.UTF_8);
            }
        }
        throw new AssertionError(name + " not found from " + new java.io.File("").getAbsolutePath());
    }
}
