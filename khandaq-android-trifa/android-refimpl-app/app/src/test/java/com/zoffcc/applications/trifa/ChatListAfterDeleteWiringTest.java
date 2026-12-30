package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox #61): every delete of a message tells the chat list once its row is gone, so the row is built again
 * from the messages left: a selection deleted here, for me or for everyone, with one person or in a group, the delete
 * of the person or member who wrote it, and a group's history or system messages removed here. The delete of a member
 * told the list nothing, and the row kept the deleted message's words and time. A row takes its words and its time
 * from one message, the one its line shows, and its place in the list from the messages left, so no row can show the
 * newest message left beside the time of the one deleted. Pinned on the sources with their comments left out.
 */
public class ChatListAfterDeleteWiringTest
{
    private static final String JAVA = "com/zoffcc/applications/trifa/";

    @Test
    public void a_selection_deleted_here_tells_the_list_right_after_each_row()
    {
        final String main = code("MainActivity.java");
        assertTrue(bare(body(main, "static class delete_selected_messages_asynchtask")).contains(
                "orma.deleteFromMessage().idEq(message_id_to_delete).execute();"
                + "AirRepository.onFriendMessageDeleted(m_to_delete.tox_friendpubkey);"));
        assertTrue(bare(body(main, "static class delete_selected_group_messages_asynchtask")).contains(
                "orma.deleteFromGroupMessage().idEq(message_id_to_delete).execute();"
                + "AirRepository.onGroupMessageDeleted(m_to_delete.group_identifier);"));
        // "Delete for me" and "Delete for everyone" are the same task; only the packet to the person differs.
        assertTrue(bare(body(code("ToolbarActionMode.java"), "private void showDeleteScopeFor1on1(")).contains(
                "delete_selected_messages(context,true,false,\"deletingMessages...\","
                + "answer==R.string.delete_for_everyone);"));
    }

    @Test
    public void a_delete_from_the_writer_tells_the_list_once_the_row_is_gone()
    {
        final String deletes = code("HelperMessageDelete.java");
        assertInOrder(body(deletes, "private static void deleteLocalFriendMessage(final Message m)"),
                      "orma.deleteFromMessage().idEq(m.id).execute();",
                      "AirRepository.onFriendMessageDeleted(m.tox_friendpubkey);");
        assertInOrder(body(deletes, "static void handleIncomingGroupDelete(final long group_number,"),
                      "orma.deleteFromGroupMessage().idEq(gm.id).execute();",
                      "AirRepository.onGroupMessageDeleted(groupIdentifier);");
    }

    @Test
    public void a_group_cleared_here_tells_the_list_too()
    {
        final String dossier = code("AirGroupDossierActivity.java");
        assertInOrder(body(dossier, "static void clearHistoryHere(final String groupId)"),
                      "TrifaToxService.orma.deleteFromGroupMessage().group_identifierEq(id).execute();",
                      "AirRepository.onGroupMessageDeleted(id);");
        assertInOrder(body(dossier, "private void askRemoveSystem()"),
                      "TrifaToxService.orma.deleteFromGroupMessage().group_identifierEq(id).tox_group_peer_pubkeyEq("
                      + "TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY).execute();",
                      "AirRepository.onGroupMessageDeleted(id);");
    }

    @Test
    public void the_list_drops_what_it_keeps_of_the_chat_and_builds_again()
    {
        final String repository = code("AirRepository.java");
        final String friend = bare(body(repository, "static void onFriendMessageDeleted(final String publicKey)"));
        assertInOrder(friend, "ChatListUiHelper.invalidate_unread_count_friend(publicKey);", "requestRefresh();");
        final String group = bare(body(repository, "static void onGroupMessageDeleted(final String groupId)"));
        assertInOrder(group, "ChatListUiHelper.invalidate_group_last_message(groupId);", "requestRefresh();");
        assertInOrder(group, "ChatListUiHelper.invalidate_unread_count_group(groupId);", "requestRefresh();");
    }

    @Test
    public void a_row_takes_its_words_and_time_from_one_message()
    {
        final String repository = code("AirRepository.java");
        final String friend = bare(body(repository, "private static AirModel.Entry friendEntry("));
        // KHANDAQ (inbox #285, docs/CHATLIST-LINE.md rule 8): a person's row shows what the conversation shows last,
        // and keeps its place in the list by when its chat last had something (AirRepository.directLast).
        assertInOrder(friend, "finalDirectLastread=directLast(publicKey,near);", "finalMessagelast=read.shown;");
        assertInOrder(friend, "finalMessagelast=read.shown;", "finallongactivity=read.activityMs;");
        // Inbox #81: the open conversation reads a group's row too.
        final String group = bare(body(repository, "static AirModel.Entry groupEntry(final Context context, final GroupDB group, "
                                                          + "final int transitCount,"));
        assertInOrder(group, "finalGroupMessagelast=ChatListUiHelper.group_last_message(groupId);",
                      "finallongactivity=last==null?0L:ChatListUiHelper.normalize_message_timestamp_ms("
                      + "GroupMessageLayoutHelper.effectiveSortTimestampMs(last));");
        assertFalse(group.contains("group_last_message_timestamp_ms("));
        // The place in the list is that time.
        assertTrue(bare(body(code("AirModel.java"), "static Comparator<Entry> rowOrder()")).contains(
                "if(first.activity!=second.activity){returnfirst.activity>second.activity?-1:1;}"));
    }

    private static void assertInOrder(final String text, final String first, final String then)
    {
        final String code = bare(text);
        final int at = code.indexOf(bare(first));
        assertTrue(first, at >= 0);
        assertTrue(then, code.indexOf(bare(then), at + 1) > at);
    }

    private static String code(final String name)
    {
        for (final String root : new String[]{"src/main/java/", "app/src/main/java/"})
        {
            // Gradle runs unit tests from the module directory; an IDE may use the project root.
            final File file = new File(root + JAVA + name);
            if (file.isFile())
            {
                try
                {
                    return AntispamOnRequestTest.code(new String(Files.readAllBytes(file.toPath()),
                                                                 StandardCharsets.UTF_8));
                }
                catch (final IOException e)
                {
                    throw new AssertionError(name, e);
                }
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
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
}
