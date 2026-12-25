package com.zoffcc.applications.trifa;

import org.junit.Test;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.2 rule 2, 12.4 rules 12 and 13, rules 53 and 56): what a file of
 * ours sent in a topic carries. Its id carries the topic, read as the send is confirmed and before the reply it takes;
 * its caption, the location pin and the notice of a large file open with the block of the topic. The paths need
 * toxcore and the screen of the group, so these pin them in the source.
 */
public class ForumTopicFilesTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    /**
     * Rule 53, 12.4: a send of files to the group on screen goes into the topic of the message its reply answers, else
     * into that of the place on screen, read as it is confirmed, before the bar gives its reply to the first file.
     */
    @Test
    public void a_send_of_files_takes_its_topic_as_it_is_confirmed_before_its_reply() throws Exception
    {
        final String reply = bare(read(JAVA + "HelperFileReply.java"));
        assertInOrder(body(reply, "staticSendReplyforGroupFile(@NullablefinalStringgroupId)"),
                      "finalStringtopic=topicForGroupSend(groupId);",
                      "returnnewSendReply(takeForGroupFile(groupId),topic);");
        assertInOrder(body(reply, "staticStringtopicForGroupSend(@NullablefinalStringgroupId)"),
                      "finalGroupMessageListActivitychat=chatShowing(groupId);",
                      "returnchat.get_current_place().sendsInto(ChatReplyPreviewController.peekPending());");
    }

    /** 12.4 rules 12 and 13: each file of the send takes its id with the topic of the send, as its row is written. */
    @Test
    public void a_file_of_ours_takes_its_id_with_the_topic_of_its_send() throws Exception
    {
        final String row = body(bare(read(JAVA + "GroupMessageListActivity.java")),
                                "booleanuse_file_size_manual,finalbooleanstartTransferImmediately,"
                                + "@NullablefinalHelperFileReply.SendReplyreply)");
        assertInOrder(row, "finalStringtopic=(reply==null)?null:reply.topic;",
                      "m.msg_id_hash=ForumTopicRules.fileIdIn(album_item_id,topic).toUpperCase(java.util.Locale.ROOT);",
                      "MainActivity.tox_messagev3_get_new_message_id(hash_bytes);",
                      "m.msg_id_hash=ForumTopicRules.fileIdIn(bytebuffer_to_hexstring(hash_bytes,true),topic);",
                      "finallongrow_id=insert_into_group_message_db(m,true);");
    }

    /**
     * 12.2 rule 2: the caption of a photo or of an album stands where its file stands, and every part of it opens with
     * the block of that topic, written with its batch or as it goes, in the room a part has after it.
     */
    @Test
    public void a_caption_opens_every_part_with_the_block_of_the_topic_of_its_file() throws Exception
    {
        assertTrue(body(bare(read(JAVA + "OutgoingAttachmentQueue.java")), "privatestaticvoidstageGroupBatch(")
                           .contains("MediaSendPreviewHelper.writeWaitingGroupCaption(last.groupId,caption,"
                                     + "fileSentTimestamp(last.groupId,last.msgIdHash),"
                                     + "ForumTopicRules.fileTopic(last.msgIdHash,true));"));
        final String preview = bare(read(JAVA + "MediaSendPreviewHelper.java"));
        assertInOrder(body(preview, "staticList<Long>writeWaitingGroupCaption("),
                      "finalStringblock=ForumTopicRules.blockFor(topic);",
                      "finalList<int[]>parts=AirGroupModel.textParts(trimmed,trimmed,topic);",
                      "groupId,group_num,block+trimmed.substring(parts.get(j)[0],parts.get(j)[1]),at,");
        assertTrue(preview.contains("sendCaptionParts(groupId,group_num,trimmed,parts,first_sent_timestamp,"
                                    + "ForumTopicRules.blockFor(topic))"));
        assertInOrder(body(preview, "privatestaticvoidsendCaptionParts("),
                      "GroupWholeSend.waits(groupId,block+trimmed.substring(parts.get(0)[0],parts.get(0)[1]),true);",
                      "ownGroupTextRow(groupId,group_num,block+trimmed.substring(parts.get(j)[0],parts.get(j)[1]),",
                      "finalStringmsg=block+trimmed.substring(parts.get(i)[0],parts.get(i)[1]);",
                      "ownGroupTextRow(groupId,group_num,block+trimmed.substring(parts.get(j)[0],parts.get(j)[1]),");
    }

    /**
     * 12.2 rule 2, rule 56: the notice of a large file opens with the block of the topic that the id of its file
     * names, as it goes after the BEGIN and as its hash is made again for a BEGIN after a restart.
     */
    @Test
    public void the_notice_of_a_large_file_opens_with_the_block_of_its_file() throws Exception
    {
        assertTrue(bare(read(JAVA + "NgcGroupFileTransfer.java")).contains(
                "LargeFileOffer.noticeText(MainActivity.context_s,g,fileSize)"));
        assertTrue(body(bare(read(JAVA + "LargeFileOffer.java")), "privatestaticbyte[]fallbackNotice(").contains(
                "LargeFileRules.noticeHash(noticeText(context,g,g.filesize))"));
    }
}
