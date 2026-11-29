package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (26.11.2026): a private message of a group reaches only its two members
 * (DESIGN-group-contacts-private-mentions.md): the history this phone serves to a member never holds one,
 * and Reply on one answers privately instead of quoting it to the group.
 */
public class GroupPrivateMessagesTest
{
    @Test
    public void the_history_served_to_a_member_never_holds_a_private_message() throws Exception
    {
        final String helper = read("HelperGroup.java");
        final int serve = helper.indexOf("final Runnable serve_history = new Runnable()");
        assertTrue(serve >= 0);
        final int query = helper.indexOf("orma.selectFromGroupMessage()", serve);
        final int rows = helper.indexOf(".toList()", query);
        assertTrue(query > serve && rows > query);
        assertTrue(helper.substring(query, rows).contains(".private_messageEq(0)"));
        // KHANDAQ (29.11.2026, P0): and each row it brings is checked itself before it goes
        // (NgcHistoryServePolicyTest).
        final int check = helper.indexOf("if (!NgcHistoryServePolicy.isServable(gm))", rows);
        assertTrue(check > rows);
        assertTrue(check < helper.indexOf("send_ngch_syncfile(group_identifier, peer_pubkey, gm)", rows));
        assertTrue(check < helper.indexOf("send_ngch_syncmsg(group_identifier, peer_pubkey, gm)", rows));
        // That query is the only one that serves history: one sender of synced texts and one of files.
        assertTrue(helper.indexOf("send_ngch_syncmsg(group_identifier, peer_pubkey, gm)")
                   == helper.lastIndexOf("send_ngch_syncmsg(group_identifier, peer_pubkey, gm)"));
        assertTrue(helper.indexOf("send_ngch_syncfile(group_identifier, peer_pubkey, gm)")
                   == helper.lastIndexOf("send_ngch_syncfile(group_identifier, peer_pubkey, gm)"));
    }

    /**
     * KHANDAQ (29.11.2026, P0): a private message served back as history, by a client that lost its private mark, came in
     * as a message of the group beside the private one: the private row keeps no message id for the dedup by id and
     * words, and Reply on the copy quoted the private words into the group. It is known by its author and its words now.
     */
    @Test
    public void a_private_message_served_back_as_history_is_not_stored_again() throws Exception
    {
        final String member = "B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2";
        final com.zoffcc.applications.sorm.GroupMessage theirs = new com.zoffcc.applications.sorm.GroupMessage();
        theirs.private_message = 1;
        theirs.direction = 0;
        theirs.tox_group_peer_pubkey = member;
        theirs.text = "Only for you";
        theirs.message_id_tox = "";
        assertTrue(HelperGroup.is_private_twin(theirs, member.toLowerCase(java.util.Locale.ROOT), "Only for you"));
        // Other words, another author, or a message of the group, are not it.
        assertFalse(HelperGroup.is_private_twin(theirs, member, "Only for you!"));
        assertFalse(HelperGroup.is_private_twin(theirs, member.replace('B', 'C'), "Only for you"));
        assertFalse(HelperGroup.is_private_twin(theirs, "", "Only for you"));
        assertFalse(HelperGroup.is_private_twin(theirs, member, null));
        theirs.private_message = 0;
        assertFalse(HelperGroup.is_private_twin(theirs, member, "Only for you"));
        assertFalse(HelperGroup.is_private_twin(null, member, "Only for you"));

        // The sync asks before it stores anything.
        final String helper = read("HelperGroup.java");
        final int sync = helper.indexOf("static void group_message_add_from_sync(");
        final int ask = helper.indexOf("if (has_private_group_message_by_author_and_text(group_identifier, peer_pubkey, message))", sync);
        final int insert = helper.indexOf("insert_into_group_message_db(", sync);
        assertTrue(sync >= 0 && ask > sync && insert > ask);
        final int query = helper.indexOf("static boolean has_private_group_message_by_author_and_text(");
        final String lookup = helper.substring(query, helper.indexOf("return false;\n    }", query));
        assertTrue(lookup.contains("private_messageEq(1)."));
        assertTrue(lookup.contains("is_private_twin(row, author_pubkey, message_text)"));
    }

    @Test
    public void reply_on_a_private_message_answers_privately_and_quotes_nothing_into_the_group() throws Exception
    {
        final String reply = read("ChatReplyPreviewController.java");
        final int start = reply.indexOf("static void startReplyToGroupMessage(");
        final int guard = reply.indexOf("if (message.private_message != 0)", start);
        final int quote = reply.indexOf("show(context, meta);", start);
        assertTrue(start >= 0 && guard > start && quote > guard);
        final String branch = reply.substring(guard, reply.indexOf('}', guard));
        assertTrue(branch.contains("answerPrivately(context, message);"));
        assertTrue(branch.contains("return;"));
        assertTrue(reply.contains("GroupMemberActions.showPrivateMessageDialog("));
    }

    private static String read(final String name) throws IOException
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + "src/main/java/com/zoffcc/applications/trifa/" + name);
            if (f.isFile())
            {
                return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }
}
