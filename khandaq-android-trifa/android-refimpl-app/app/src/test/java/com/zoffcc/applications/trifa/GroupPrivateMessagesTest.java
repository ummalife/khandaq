package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.Assert.assertEquals;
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
        // KHANDAQ (docs/NETWORK.md C6 rule 36): the long part's query, after it, leaves private rows out too, and its
        // rows go through NgcHistoryCatchUp.longPart, which asks NgcHistoryServePolicy of each (NgcHistoryCatchUpTest).
        final int longQuery = helper.indexOf("orma.selectFromGroupMessage()", rows);
        final int longRows = helper.indexOf(".toList()", longQuery);
        assertTrue(longQuery > rows && longRows > longQuery);
        assertTrue(helper.substring(longQuery, longRows).contains(".private_messageEq(0)"));
        assertTrue(helper.indexOf("NgcHistoryCatchUp.longPart(", serve) < longQuery);
        final String catchUp = read("NgcHistoryCatchUp.java");
        assertTrue(catchUp.indexOf("return NgcHistoryServePolicy.isServable(gm) && AutoDeleteGroup.serves(gm);")
                   > catchUp.indexOf("static final Rows APP = new Rows()"));
        // KHANDAQ (docs/NETWORK.md rule 74): the private catch-up's query, after them, leaves private rows out too; its
        // rows go through NgcHistoryCatchUp.privatePart with the app's rows, whose check above asks
        // NgcHistoryServePolicy of each, and each is asked again as it goes, before its signed copy and its text.
        final int privateServe = helper.indexOf("static void serve_private_catch_up(");
        assertTrue(privateServe > longRows);
        final int privateQuery = helper.indexOf("orma.selectFromGroupMessage()", privateServe);
        final int privateRows = helper.indexOf(".toList()", privateQuery);
        assertTrue(privateQuery > privateServe && privateRows > privateQuery);
        assertTrue(helper.substring(privateQuery, privateRows).contains(".private_messageEq(0)"));
        final int privatePart = helper.indexOf("NgcHistoryCatchUp.privatePart(", privateServe);
        assertTrue(privatePart > privateServe && privatePart < privateQuery);
        final int privateLoop = helper.indexOf("for (final GroupMessage gm : part.rows)", privateRows);
        final int appRows = helper.indexOf("NgcHistoryCatchUp.APP);", privateRows);
        assertTrue(appRows > privateRows && privateLoop > appRows);
        // KHANDAQ (GRP-28): its files with it, each to go as its signed record alone.
        assertTrue(catchUp.indexOf("return part(stored, sinceSeconds, nowMs, firstSeenMs, asker, device, true);")
                   > catchUp.indexOf("static LongPart privatePart("));
        assertTrue(catchUp.indexOf("|| !device.serves(gm))") > catchUp.indexOf("private static LongPart part("));
        final int signedCopy = helper.indexOf("NgcSignedHistory.sendSignedTextTo(group_identifier, peer_pubkey, gm)",
                                              privateLoop);
        final int privateText = helper.indexOf("send_ngch_syncmsg(group_identifier, peer_pubkey, gm)", privateLoop);
        assertTrue(signedCopy > privateLoop && privateText > signedCopy);
        for (final String asked : new String[]{"if (!AutoDeleteGroup.serves(gm))", "if (!GroupModeration.serves(gm))"})
        {
            final int at = helper.indexOf(asked, privateLoop);
            assertTrue(asked, at > privateLoop && at < signedCopy);
        }
        // Those three queries are the only ones that serve history: three senders of synced texts, the 130 minutes',
        // the long part's and the private catch-up's, and one of files.
        final int firstText = helper.indexOf("send_ngch_syncmsg(group_identifier, peer_pubkey, gm)");
        final int longText = helper.indexOf("send_ngch_syncmsg(group_identifier, peer_pubkey, gm)", firstText + 1);
        assertTrue(longText > helper.indexOf("for (final GroupMessage gm : long_part.rows)", serve));
        assertTrue(privateText == helper.indexOf("send_ngch_syncmsg(group_identifier, peer_pubkey, gm)", longText + 1));
        assertTrue(privateText == helper.lastIndexOf("send_ngch_syncmsg(group_identifier, peer_pubkey, gm)"));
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
        final int sync = helper.indexOf("static boolean group_message_add_from_sync(");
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
        // KHANDAQ (inbox #99): show takes whether the field takes the focus too.
        final int quote = reply.indexOf("show(context, meta", start);
        assertTrue(start >= 0 && guard > start && quote > guard);
        final String branch = reply.substring(guard, reply.indexOf('}', guard));
        assertTrue(branch.contains("answerPrivately(context, message);"));
        assertTrue(branch.contains("return;"));
        assertTrue(reply.contains("GroupMemberActions.showPrivateMessageDialog("));
    }

    /**
     * KHANDAQ (30.11.2026): a private message holds 1371 bytes (AirGroupModel.PRIVATE_LIMIT_BYTES), one less
     * than a group message: every released toxcore refuses 1372 when it arrives, and the sender then drops the
     * member. Each way one goes, the member's sheet (also opened by Write to a moderator and by Reply on a
     * private message) and the member's own screen, sends through sendPrivateGroupMessage, which checks the
     * length before toxcore. KHANDAQ (GRP-28): so does the notice of our file of v2 to each member alone
     * (LargeFileOffer.noticeToMember). Nothing else in the app calls toxcore's private send.
     */
    @Test
    public void every_private_message_is_checked_for_its_length_before_toxcore() throws Exception
    {
        final String actions = read("GroupMemberActions.java");
        final int send = actions.indexOf("static boolean sendPrivateGroupMessage(");
        final int check = actions.indexOf("AirGroupModel.privateOverflow(text)", send);
        final int tox = actions.indexOf("tox_group_send_private_message_by_peerpubkey(group_num", send);
        assertTrue(send >= 0);
        assertTrue(check > send);
        assertTrue(tox > check);
        assertTrue(read("GroupPeerInfoActivity.java").contains("GroupMemberActions.sendPrivateGroupMessage("));
        final String offer = read("LargeFileOffer.java");
        final int notice = offer.indexOf("static void noticeToMember(");
        final int noticeCheck = offer.indexOf("AirGroupModel.privateOverflow(notice)", notice);
        final int noticeTox = offer.indexOf("tox_group_send_private_message(groupNum", notice);
        assertTrue(notice >= 0);
        assertTrue(noticeCheck > notice);
        assertTrue(noticeTox > noticeCheck);

        final Pattern call = Pattern.compile("tox_group_send_private_message\\w*\\s*\\(");
        int calls = 0;
        for (final Path source : mainSources())
        {
            final String text = new String(Files.readAllBytes(source), StandardCharsets.UTF_8);
            final Matcher found = call.matcher(text);
            while (found.find())
            {
                final String line = text.substring(text.lastIndexOf('\n', found.start()) + 1, found.start());
                if (line.contains(" native ") || ("MainActivity.java".equals(source.getFileName().toString())
                                                  && (line.contains("public static int ")
                                                      || "return".equals(line.trim()))))
                {
                    // MainActivity's declarations of the JNI functions, and their String forms that pass the UTF-8
                    // bytes on (batch 0.2.111, GroupTextBytesTest).
                    continue;
                }
                calls++;
                if ("LargeFileOffer.java".equals(source.getFileName().toString()))
                {
                    assertEquals(noticeTox, found.start());
                    continue;
                }
                assertEquals(source.toString(), "GroupMemberActions.java", source.getFileName().toString());
                assertEquals(tox, found.start());
            }
        }
        assertEquals(2, calls);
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

    /** Every Java and Kotlin source of the app. */
    private static List<Path> mainSources() throws IOException
    {
        for (final String root : new String[]{"", "app/"})
        {
            final File dir = new File(root + "src/main/java");
            if (dir.isDirectory())
            {
                try (Stream<Path> paths = Files.walk(dir.toPath()))
                {
                    return paths.filter(p -> p.toString().endsWith(".java") || p.toString().endsWith(".kt"))
                                .collect(Collectors.toList());
                }
            }
        }
        throw new AssertionError("src/main/java not found from " + new File("").getAbsolutePath());
    }
}
