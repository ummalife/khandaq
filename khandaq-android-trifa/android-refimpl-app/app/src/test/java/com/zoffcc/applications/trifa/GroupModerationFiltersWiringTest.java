package com.zoffcc.applications.trifa;

import org.junit.Test;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 30, 32, 36 and 37, section 17): where the app asks the entries of a
 * group's moderation. Each way a message of the group comes is checked where a deleted one is checked today, before its
 * row, its file or anything that tells of it; each way the history is served leaves out what they keep out where it
 * chooses its rows, and a serve that paces its rows asks again as each goes; and the author's own delete takes the copy
 * of a file, its transfer and its notification, as a deletion of the moderation does. What the checks say, case by
 * case, is GroupModerationAdmitsTest's; the receive and serve paths run in GroupModerationStoreTest and
 * GroupLongCatchUpServeTest.
 */
public class GroupModerationFiltersWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void a_text_that_comes_live_is_checked_before_anything_tells_of_it()
    {
        final String live = bare(body(read(JAVA + "HelperGroup.java"),
                                      "static void android_tox_callback_group_message_cb_method_wrapper("));
        assertInOrder(live, "message_id_=fourbytes_of_long_to_hex(message_id);",
                      "if(!is_private_message&&!GroupModeration.admitsLive(group_id,sender_pubkey_for_echo,"
                      + "GroupModerationRules.WHAT_MESSAGE,message_id_)){return;}",
                      "on_group_message_received_from_peer(", "insert_into_group_message_db(");
    }

    @Test
    public void a_text_of_the_history_is_checked_where_a_deleted_one_is_by_the_time_its_author_wrote()
    {
        final String helper = read(JAVA + "HelperGroup.java");
        // Every way of the history ends here, the relay's (MainActivity, a friend's sync) included.
        assertInOrder(bare(body(helper, "static boolean group_message_add_from_sync(")),
                      "if(HelperMessageDelete.isDeletedGroupText(group_identifier,peer_pubkey,message_id,message))",
                      "if(!GroupModeration.admitsHistory(group_identifier,peer_pubkey,"
                      + "GroupModerationRules.WHAT_MESSAGE,message_id,sent_timestamp_in_ms)){returnfalse;}",
                      "take_relayed_text_of_own_previous_key(", "insert_into_group_message_db(");
        // Our own text relayed back (rule 34).
        assertInOrder(bare(body(helper, "private static void take_own_relayed_text(")),
                      "if(HelperMessageDelete.isDeletedGroupText(gid,author_pubkey,entry.messageId,text))",
                      "finallongsent_ms=entry.sentSeconds*1000L;"
                      + "if(!GroupModeration.admitsHistory(gid,author_pubkey,GroupModerationRules.WHAT_MESSAGE,"
                      + "entry.messageId,sent_ms)){return;}",
                      "orma.updateGroupMessage()", "insert_into_group_message_db(m,false);");
    }

    @Test
    public void a_file_that_comes_live_is_checked_before_its_row_its_bytes_or_its_transfer()
    {
        final String helper = read(JAVA + "HelperGroup.java");
        // 01 11: a file of one packet.
        assertInOrder(bare(body(helper, "static void handle_incoming_group_file(long group_number,")),
                      "if(HelperMessageDelete.isDeletedGroupFile(group_id,peer_pubkey,m.msg_id_hash))",
                      "if(!GroupModeration.admitsLive(group_id,peer_pubkey,GroupModerationRules.WHAT_FILE,"
                      + "m.msg_id_hash)){return;}",
                      "GroupFileSignature.onOffer(", "save_group_incoming_file(", "insert_into_group_message_db(");
        // 01 12 and 02 12: a BEGIN, by the member that sends it, before an assembly or a row.
        assertInOrder(bare(body(read(JAVA + "NgcGroupFileTransfer.java"), "static void handleIncomingBegin(")),
                      "if(HelperMessageDelete.isDeletedGroupFile(groupId,beginFromPubkey,msgIdHex))",
                      "if(!GroupModeration.admitsLive(groupId,beginFromPubkey,GroupModerationRules.WHAT_FILE,"
                      + "msgIdHex)){return;}",
                      "finalIncomingAssemblyexistingAsm=assemblies.get(assemblyKey);",
                      "HelperGroup.handle_incoming_group_file_begin(");
        // Its end: an entry taken while it came takes the copy put together.
        assertInOrder(bare(body(helper, "static void handle_incoming_group_file_complete(")),
                      "if(HelperMessageDelete.isDeletedGroupFile(group_id,peer_pubkey,msgIdHex))",
                      "if(!GroupModeration.admitsLive(group_id,peer_pubkey,GroupModerationRules.WHAT_FILE,msgIdHex))"
                      + "{delete_received_group_file_copy(asm.outPath);return;}",
                      "finalGroupMessagem=newGroupMessage();", "insert_into_group_message_db(");
    }

    @Test
    public void a_file_of_the_history_and_the_record_of_one_are_checked_by_the_time_its_author_wrote()
    {
        // 01 03, and 02 62 to 02 64 of a new member's session: before its bytes are written.
        assertInOrder(bare(body(read(JAVA + "HelperGroup.java"), "private static boolean group_file_add_from_sync(")),
                      "if(HelperMessageDelete.isDeletedGroupFile(group_identifier,original_sender_peerpubkey,"
                      + "message_id_hash))",
                      "if(!GroupModeration.admitsHistory(group_identifier,original_sender_peerpubkey,"
                      + "GroupModerationRules.WHAT_FILE,message_id_hash,timestamp)){returnfalse;}",
                      "save_group_incoming_file(", "insert_into_group_message_db(");
        // 02 53: dropped with a file deleted here, before its sources, its row or a request of its bytes.
        final String records = read(JAVA + "GroupFileRecordClient.java");
        assertInOrder(bare(body(records, "static int take(")),
                      "||d.deleted(groupId,author,r.fileIdHex)||d.keptOut(groupId,author,r.fileIdHex,r.ts)){"
                      + "returnDROPPED;}",
                      "GroupFileSignature.recordProof(groupId,r);");
        assertTrue(bare(body(records, "public boolean keptOut(")).contains(
                "return!GroupModeration.admitsHistory(groupId,authorKey,GroupModerationRules.WHAT_FILE,fileIdHex,"
                + "tsSeconds*1000L);"));
    }

    @Test
    public void an_edit_and_a_reaction_are_checked_live_and_the_authors_own_delete_is_not()
    {
        assertInOrder(bare(body(read(JAVA + "HelperMessageEdit.java"), "static void handleIncomingGroupEdit(")),
                      "HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX.equals(messageIdHex)){return;}"
                      + "if(!GroupModeration.admitsLive(groupIdentifier,senderPubkey,GroupModerationRules.WHAT_EDIT,"
                      + "null)){return;}",
                      "orma.selectFromGroupMessage()", "EditHistoryBook.was(gm);", "orma.updateGroupMessage()");
        assertInOrder(bare(body(read(JAVA + "HelperMessageReaction.java"), "static void handleIncomingGroupReaction(")),
                      "if(self!=null&&self.equalsIgnoreCase(senderPubkey)){return;}",
                      "if(!GroupModeration.admitsLive(groupIdentifier,senderPubkey,GroupModerationRules.WHAT_REACTION,"
                      + "null)){return;}",
                      "finalStringauthorPubkey=groupReactionAuthor(anchorType,data);", "orma.updateGroupMessage()");
        // Their 01 42 of a message of their own is taken as today, banned or not (rule 32).
        assertFalse(body(read(JAVA + "HelperMessageDelete.java"), "static void handleIncomingGroupDelete(")
                            .contains("GroupModeration."));
    }

    @Test
    public void every_way_of_the_history_serves_nothing_that_the_entries_keep_out()
    {
        // The 130 minutes and their long part, row by row as each goes, a record of a file in its row's place: an
        // entry taken during a serve keeps out what follows. The long part and the records of files are asked of
        // where they choose their rows too.
        assertInOrder(bare(body(read(JAVA + "HelperGroup.java"), "static void sync_group_message_history(final long "
                                                                 + "group_number, final long peer_id, final long "
                                                                 + "long_since)")),
                      "Iterator<com.zoffcc.applications.sorm.GroupMessage>i1=rows_of_serve.iterator();",
                      "GroupMessagegm=(GroupMessage)i1.next();if(!GroupModeration.serves(gm)){continue;}"
                      + "if(!NgcHistoryServePolicy.isServable(gm)){continue;}",
                      "send_ngch_syncfile(group_identifier,peer_pubkey,gm);",
                      "send_ngch_syncmsg(group_identifier,peer_pubkey,gm)",
                      "for(finalGroupMessagegm:long_part.rows){try{"
                      + "if(!AutoDeleteGroup.serves(gm)){file_records.drop(gm);continue;}"
                      + "if(!GroupModeration.serves(gm)){file_records.drop(gm);continue;}",
                      "file_records.send(gm);",
                      "NgcSignedHistory.sendSignedTextTo(group_identifier,peer_pubkey,gm)");
        // The catch-up of a private group (docs/NETWORK.md rule 74), row by row as each goes too, and (GRP-28) the
        // record of each file with them, as the long part's.
        assertInOrder(bare(body(read(JAVA + "HelperGroup.java"), "static void serve_private_catch_up(final long "
                                                                 + "group_number, final long peer_id, final long "
                                                                 + "since)")),
                      "NgcHistoryCatchUp.privatePart(",
                      "for(finalGroupMessagegm:part.rows){if(!AutoDeleteGroup.serves(gm)){file_records.drop(gm);"
                      + "continue;}if(!GroupModeration.serves(gm)){file_records.drop(gm);continue;}",
                      "file_records.send(gm);",
                      "NgcSignedHistory.sendSignedTextTo(group_identifier,peer_pubkey,gm)");
        for (final String chooser : new String[]{"NgcHistoryCatchUp.java", "GroupFileRecordServer.java"})
        {
            assertTrue(chooser, bare(body(read(JAVA + chooser), "public boolean serves(final GroupMessage gm)")).equals(
                    "{if(!GroupModeration.serves(gm)){returnfalse;}"
                    + "returnNgcHistoryServePolicy.isServable(gm)&&AutoDeleteGroup.serves(gm);}"));
        }
        // The history for new members: counted nowhere, and asked again as each row and each record goes.
        final String server = read(JAVA + "NewMemberHistoryServer.java");
        assertTrue(bare(server).contains(
                "finalbooleankept=servable&&GroupModeration.serves(gm);rows.add(newNewMemberHistory.Row("
                + "gm.sent_timestamp/1000L,text,bytes,gm.file_name,picture?NewMemberHistory.PREVIEW_MAX:-1L,kept,"));
        for (final String goes : new String[]{"private static void serve(", "private static int sendRecords("})
        {
            assertTrue(goes, bare(body(server, goes)).contains(
                    "if(!AutoDeleteGroup.serves(gm)){records.drop(gm);continue;}"
                    + "if(!GroupModeration.serves(gm)){records.drop(gm);continue;}"
                    + "AutoDeleteGroup.beforeServe(groupId,asker,gm);"));
        }
        // A file of a member that this device holds (02 54, GRP-28): as a file deleted here.
        final String holder = read(JAVA + "GroupFileHolderServe.java");
        assertTrue(bare(body(holder, "public boolean deleted(final GroupMessage row)"))
                           .equals("{returnHelperMessageDelete.isDeletedGroupFile(row.group_identifier,"
                                   + "row.tox_group_peer_pubkey,row.msg_id_hash)||!GroupModeration.serves(row);}"));
    }

    /**
     * Rule 36 for a row of a file that this device stored before the entry came, as a ban leaves it: it reads the
     * entries as rule 37 reads a row it would serve, and its sources read them where a source is looked for (a tap, a
     * source that comes, whether one is there: GroupFileSourcesTest's wiring), where a BEGIN or a chunk of it comes,
     * and where the tail of a BEGIN goes to it.
     */
    @Test
    public void a_row_that_a_late_ban_leaves_takes_none_of_its_files_bytes()
    {
        assertTrue(bare(body(read(JAVA + "GroupModeration.java"), "static boolean takesBytes(")).equals(
                "{returnserves(row);}"));
        final String sources = read(JAVA + "GroupFileSources.java");
        assertTrue(bare(body(sources, "private static List<String> sourcesNow(")).startsWith(
                "{if(!GroupModeration.takesBytes(row)){returnCollections.emptyList();}"));
        assertInOrder(bare(body(sources, "static boolean notAsked(")), "if(!sourced(row)||fromKey==null){returnfalse;}",
                      "if(!GroupModeration.takesBytes(row)){returntrue;}", "finalStringasked=asked(row);");
        assertInOrder(bare(body(sources, "static boolean chunksOpen(")), "if(!sourced(row)){returntrue;}",
                      "if(!GroupModeration.takesBytes(row)){returnfalse;}", "finalStringasked=asked(row);");
        assertTrue(bare(body(sources, "static boolean takesBegin(")).startsWith(
                "{if(!sourced(row)||fromKey==null||fromKey.equalsIgnoreCase(row.tox_group_peer_pubkey)"
                + "||!GroupModeration.takesBytes(row)){returnfalse;}"));
        assertTrue(bare(body(read(JAVA + "GroupFileSignature.java"), "private static void keepTailOfBegin(")).contains(
                "if(GroupModeration.takesBytes(row)&&GroupFileTailBook.keepUnlessKept(row,offer.tail))"
                + "{r.redraw(row);}"));
    }

    /**
     * Rules 32 and 36 from the moment an entry is taken: a file under way whose row takes no more of its bytes stops,
     * as on Cancel, when the ban is taken, at a chunk of it that finds no assembly, and at its end
     * (GroupModerationTransferTest).
     */
    @Test
    public void a_file_under_way_stops_from_the_moment_an_entry_keeps_it_out()
    {
        assertTrue(bare(body(read(JAVA + "GroupModeration.java"), "public void banHeld(")).endsWith(
                "NgcGroupFileTransfer.stopKeptOut(groupId);}"));
        final String transfer = read(JAVA + "NgcGroupFileTransfer.java");
        assertTrue(bare(body(transfer, "private static void completeReceive(")).startsWith(
                "{if(stopIfKeptOut(asm,msgIdHex)){return;}"));
        assertInOrder(bare(body(transfer, "static void handleIncomingChunk(")),
                      "finalGroupMessagedbMessage=HelperGroup.find_group_message_by_msg_id_hash(groupId,msgIdHex);",
                      "if(dbMessage!=null&&dbMessage.direction==0&&!GroupModeration.takesBytesNow(dbMessage))"
                      + "{HelperGroup.stop_ngc_incoming_file(dbMessage);return;}",
                      "&&GroupFileSources.chunksOpen(dbMessage,peerPubkeyOf(groupNumber,peerId))){asm=");
    }

    @Test
    public void the_authors_own_delete_takes_the_copy_of_a_file_its_transfer_and_its_notification()
    {
        final String deletes = read(JAVA + "HelperMessageDelete.java");
        assertInOrder(bare(body(deletes, "private static void dropFilesAndNotification(final GroupMessage gm)")),
                      "HelperGroup.cancel_ngc_file_send_by_user(gm.group_identifier,gm.msg_id_hash);",
                      "NgcGroupFileTransfer.dropIncoming(gm.group_identifier,gm.msg_id_hash,gm.filename_fullpath);",
                      "MainActivity.delete_files_of_group_message(gm);",
                      "HelperMsgNotification.change_msg_notification(TRIFAGlobals.NOTIFICATION_EDIT_ACTION."
                      + "NOTIFICATION_EDIT_ACTION_REMOVE.value,ForumTopicPlace.chatIdOfRow(gm),null,null);");
        // A deletion of the moderation (GroupModeration.AppPlatform.apply) and the end of an auto-delete.
        assertInOrder(bare(body(deletes, "static void deleteGroupMessageHere(final GroupMessage gm)")),
                      "AutoDeleteOpen.groupMessageGone(gm);dropFilesAndNotification(gm);",
                      "GROUP_TOMBSTONES.record(gm,GroupMessageTombstones.Origin.LOCAL,",
                      "orma.deleteFromGroupMessage().idEq(gm.id).execute();");
        // The author's own 01 42, once it is known to take the row.
        assertInOrder(bare(body(deletes, "static void handleIncomingGroupDelete(")),
                      "if(!takesGroupDelete(gm,senderPubkey)){return;}",
                      "GROUP_TOMBSTONES.record(gm,GroupMessageTombstones.Origin.REMOTE,",
                      "if(isFile){GroupFileTails.forget(gm.group_identifier,gm.msg_id_hash);}"
                      + "dropFilesAndNotification(gm);try{orma.deleteFromGroupMessage().idEq(gm.id).execute();");
    }
}
