package com.zoffcc.applications.trifa;

import org.junit.Test;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (X-5, docs/LARGE-FILES.md section 2, 12.12.2026): a file of a group that came whole without a tap (one packet,
 * or relayed by the history sync) and that the rule does not take (Khandaq Community's always, any under Never or off
 * Wi-Fi) keeps nothing, and its entry waits for the tap, which asks its author with REQUEST 0x14; the author answers with
 * a BEGIN and its one chunk, which fill its row. Android refused a relayed one outright, with no entry, and its tap on a
 * file of one packet asked for the history again, whose copy the row it held turned away.
 */
public class GroupSyncedFileWaitsTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void a_relayed_file_not_taken_keeps_its_row_and_nothing_of_its_bytes()
    {
        final String add = bare(body(read(JAVA + "HelperGroup.java"), "private static boolean group_file_add_from_sync("));
        assertInOrder(add,
                      "finalbooleantakes=ngc_incoming_download_allowed(group_identifier,message_id_hash,filename,",
                      "finalintsynced_file_bytes=(!takes||file_byte_buf==null)?0:file_byte_buf.length;",
                      "if(!new_member_row&&!NgcHistorySyncBudget.fits(sync_budget,synced_file_bytes))",
                      "m.filesize=file_byte_buf.length;",
                      "if(takes){save_group_incoming_file(m.path_name,m.file_name,file_byte_buf,0,file_byte_buf.length);}",
                      "NgcHistorySyncBudget.recordAccepted(sync_budget,synced_file_bytes);",
                      "insert_into_group_message_db(m,");
        // A file not taken is only said in the log: nothing returns there.
        assertTrue(add.contains("if(!takes){HelperGeneric.logI(TAG,\"group_file_add_from_sync:nottaken->anentrywaitingforatap\");}"));
        // Never refused on the rule alone any more (the budget may still refuse it, a row or its bytes).
        assertFalse(add.contains("attachmentdownloadnotallowed->droppingsyncedfile"));
    }

    @Test
    public void a_tap_on_a_file_of_one_packet_asks_its_author_with_request_0x14()
    {
        final String helper = read(JAVA + "HelperGroup.java");
        final String retry = bare(body(helper, "static void retry_group_incoming_file_download(final GroupMessage message)"));
        assertInOrder(retry, "if(NgcGroupFileTransfer.shouldUseChunkedTransfer(message.filesize)"
                             + "||NgcGroupFileTransfer.hasIncomingAssembly(message.group_identifier,"
                             + "message.msg_id_hash)||is_ngc_manual_download_requested(message.group_identifier,"
                             + "message.msg_id_hash)){",
                      "NgcGroupFileTransfer.prepareRetryReceive(message);",
                      "NgcGroupFileTransfer.sendFileResendRequest(message);", "return;}");
        // The request is the one of a file of chunks, without the cut by size once the person tapped the file, or once
        // its BEGIN is here (GroupFileOnePacketBeginTest).
        final String ngc = read(JAVA + "NgcGroupFileTransfer.java");
        assertTrue(bare(body(ngc, "static void sendFileResendRequest(final GroupMessage message)")).contains(
                "if(!shouldUseChunkedTransfer(message.filesize)&&!HelperGroup.is_ngc_manual_download_requested("
                + "message.group_identifier,message.msg_id_hash)&&!hasIncomingAssembly(message.group_identifier,"
                + "message.msg_id_hash)){return;}"));
        // A tap marks the file first, then asks.
        for (final String tap : new String[]{"ChatTransferProgressHelper.java", "ChatMediaHelper.java"})
        {
            assertInOrder(bare(read(JAVA + tap)), "HelperGroup.mark_ngc_manual_download_requested(",
                          "HelperGroup.retry_group_incoming_file_download(");
        }
    }

    @Test
    public void the_answer_of_its_author_fills_the_row_it_waits_in()
    {
        final String begin = bare(body(read(JAVA + "NgcGroupFileTransfer.java"),
                                       "static void handleIncomingBegin(final long groupNumber, final long peerId,"));
        // A BEGIN for a row held without its bytes is taken from the author that row names, the file asked for.
        assertInOrder(begin, "finalGroupMessagedbMessage=HelperGroup.find_group_message_by_msg_id_hash(groupId,msgIdHex);",
                      "if(isGroupMessageMediaReady(dbMessage,null)){GroupFileRecordClient.captionOfItsBegin(groupId,"
                      + "msgIdHex,beginFromPubkey,caption);return;}",
                      "!dbMessage.tox_group_peer_pubkey.equalsIgnoreCase(beginFromPubkey)",
                      "if(!HelperGroup.ngc_incoming_download_allowed(groupId,msgIdHex,displayFilename,totalSize,");
        // Its author answers a request for a file of any size.
        final String request = bare(body(read(JAVA + "NgcGroupFileTransfer.java"),
                                         "static void handleIncomingFileRequest("));
        assertFalse(request.contains("shouldUseChunkedTransfer("));
        assertTrue(request.contains("sendGroupFileChunked(outgoing,peerId);"));
    }
}
