package com.zoffcc.applications.trifa;

import android.content.Context;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zoffcc.applications.sorm.GroupMessage;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Locale;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.2 rule 2, 12.4 rules 12 and 13, rules 53 and 56): what a file of
 * ours sent in a topic carries. Its id carries the topic, read as the send is confirmed and before the reply it takes;
 * its caption, the location pin and the notice of a large file open with the block of the topic. The paths need
 * toxcore and the screen of the group, so these pin them in the source; the ids, a send and the notice are tested on
 * what they make.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ForumTopicFilesTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String VECTORS = "../../../tools/topics/topic_vectors.json";
    private static final String TOPIC = "91afa260d5159acd";
    private static final String BLOCK = "[KQ|t|" + TOPIC + "]\n";
    /** Ids of General of the vectors: a new file's, an album's item, a forwarded file's, a forwarded circle's. */
    private static final String RANDOM = "1C462251CABBF5ED9038FD00B3A0E84BC2C0F4F8A4770AC26D04D50CE281CB34";
    private static final String ALBUM = "4B51410140985C6A599A1F0B010301015AD0BD2575179C0731176A824928CA3A";
    private static final String FORWARD = "4B514601563474138F14438F0000E7578DD79368CD1BB9B2E4497A9348A63DEA";
    private static final String CIRCLE = "4B51560100002EE002800100563474138F14438F9ED84F8A6AC42850FD7EDFF5";

    /**
     * 12.4 rules 12 and 13: each id of the vectors that names a topic is what fileIdIn makes, for that topic, of the id
     * of General it differs from only where the topic goes: the bit and the topic of a tag, the first 12 bytes of a
     * topic tag. A file of General keeps its id.
     */
    @Test
    public void a_file_of_ours_in_a_topic_carries_it_in_its_id_as_the_vectors_have_it() throws Exception
    {
        final JsonObject vectors = JsonParser.parseString(
                new String(Files.readAllBytes(new File(VECTORS).toPath()), StandardCharsets.UTF_8)).getAsJsonObject();
        int written = 0;
        for (final JsonElement e : vectors.getAsJsonArray("fileIds"))
        {
            final JsonObject v = e.getAsJsonObject();
            final JsonElement topic = v.getAsJsonObject("expect").get("topic");
            if (!"group".equals(v.get("chat").getAsString()) || topic.isJsonNull())
            {
                continue;
            }
            final String name = v.get("id").getAsString();
            final String hex = v.get("hex").getAsString();
            final String general = ofGeneral(hex);
            assertNull(name, ForumTopicRules.fileTopic(general, true));
            assertEquals(name, ForwardLine.read(hex).kind, ForwardLine.read(general).kind);
            assertEquals(name, hex, ForumTopicRules.fileIdIn(general, topic.getAsString()));
            assertEquals(name, general, ForumTopicRules.fileIdIn(general, null));
            written++;
        }
        assertEquals("a topic tag, two album items, a forwarded file, two circles", 6, written);
    }

    /** The id of General that an id of a topic of the vectors is made from (12.4): other bytes where the topic goes. */
    private static String ofGeneral(final String hex)
    {
        final byte[] id = ForwardLine.bytes(hex);
        final int at;
        if (hex.startsWith("4B515401"))
        {
            System.arraycopy(ForwardLine.bytes(RANDOM), 0, id, 0, 12);
            return ForwardLine.hex(id);
        }
        else if (hex.startsWith("4B514101"))
        {
            id[15] &= ~0x04;
            at = 16;
        }
        else if (hex.startsWith("4B514601"))
        {
            id[13] &= ~0x01;
            at = 14;
        }
        else
        {
            id[10] &= ~0x02;
            at = 20;
        }
        for (int i = at; i < at + 8; i++)
        {
            id[i] = (byte) (0x5A + i);
        }
        return ForwardLine.hex(id);
    }

    /**
     * 12.4: the tag of each kind keeps what its document reads in it, and rule 14 reads the topic back; any other id is
     * the topic tag with the 20 bytes it ended with. No topic, an id that is no topic id, and an id that is not one of
     * 32 bytes leave the id as it is.
     */
    @Test
    public void a_tag_keeps_what_it_says_and_any_other_id_becomes_the_topic_tag()
    {
        final String up = TOPIC.toUpperCase(Locale.ROOT);
        assertEquals("4B515401" + up + RANDOM.substring(24), ForumTopicRules.fileIdIn(RANDOM, TOPIC));
        assertEquals(ALBUM.substring(0, 30) + "05" + up + ALBUM.substring(48), ForumTopicRules.fileIdIn(ALBUM, TOPIC));
        assertEquals(FORWARD.substring(0, 26) + "01" + up + FORWARD.substring(44),
                     ForumTopicRules.fileIdIn(FORWARD, TOPIC));
        assertEquals(CIRCLE.substring(0, 20) + "03" + CIRCLE.substring(22, 40) + up + CIRCLE.substring(56),
                     ForumTopicRules.fileIdIn(CIRCLE, TOPIC));
        for (final String id : new String[]{RANDOM, ALBUM, FORWARD, CIRCLE})
        {
            final String inTopic = ForumTopicRules.fileIdIn(id, TOPIC);
            assertEquals(id, TOPIC, ForumTopicRules.fileTopic(inTopic, true));
            assertNull(id, ForumTopicRules.fileTopic(inTopic, false));
            assertEquals(id, inTopic, ForumTopicRules.fileIdIn(id.toLowerCase(Locale.ROOT), TOPIC));
            for (final String none : new String[]{null, "91AFA260D5159ACD", "0000000000000000", "91afa260d5159ac"})
            {
                assertEquals(id, id, ForumTopicRules.fileIdIn(id, none));
            }
        }
        final MediaAlbum.Tag album = MediaAlbum.readTag(ForumTopicRules.fileIdIn(ALBUM, TOPIC), MediaAlbum.Where.FILE);
        assertEquals("40985c6a599a1f0b", album.albumId);
        assertEquals(1, album.index);
        assertEquals(3, album.count);
        assertEquals(1, album.videos);
        assertTrue(album.hasCaption);
        final VideoMessages.Tag circle = VideoMessages.readTag(ForumTopicRules.fileIdIn(CIRCLE, TOPIC));
        assertEquals(12000, circle.durationMs);
        assertEquals(640, circle.side);
        assertEquals("563474138F14438F", ForwardLine.read(ForumTopicRules.fileIdIn(CIRCLE, TOPIC)).forwardId);
        assertEquals("ABCD", ForumTopicRules.fileIdIn("ABCD", TOPIC));
        assertNull(ForumTopicRules.fileIdIn(null, TOPIC));
    }

    /** Every file of a send goes into its topic, and only the first takes its reply; a send to none goes to General. */
    @Test
    public void every_file_of_a_send_goes_into_its_topic_and_the_first_takes_its_reply()
    {
        final String header = "[KQ|7|ABCDEF12|1731370000000|Family]\nHello\n[KQ/end]\n";
        final HelperFileReply.SendReply send = new HelperFileReply.SendReply(header, TOPIC);
        assertEquals(TOPIC, send.topic);
        assertEquals(header, send.take());
        assertNull(send.take());
        assertEquals(TOPIC, send.topic);
        assertNull(new HelperFileReply.SendReply(header).topic);
        assertNull(HelperFileReply.topicForGroupSend(null));
        assertNull(HelperFileReply.topicForGroupSend("-1"));
        final HelperFileReply.SendReply none = HelperFileReply.forGroupFile("-1");
        assertNull(none.topic);
        assertNull(none.take());
    }

    /** Rule 56: the notice of our large file in a topic opens with the block of the topic its id names. */
    @Test
    public void the_notice_of_a_large_file_in_a_topic_opens_with_its_block()
    {
        final Context context = new GroupRelayedHistoryTest.AppStrings(RuntimeEnvironment.getApplication());
        final long size = 1_288_490_189L;
        final String words = LargeFileOffer.noticeText(context, "lesson.mp4", size);
        assertTrue(words, words.contains("lesson.mp4"));
        final GroupMessage g = new GroupMessage();
        g.file_name = "lesson.mp4";
        g.filesize = size;
        for (final String id : new String[]{RANDOM, ALBUM, FORWARD, CIRCLE})
        {
            g.msg_id_hash = ForumTopicRules.fileIdIn(id, TOPIC);
            assertEquals(id, BLOCK + words, LargeFileOffer.noticeText(context, g, size));
            g.msg_id_hash = id;
            assertEquals(id, words, LargeFileOffer.noticeText(context, g, size));
        }
    }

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

    /**
     * 12.2 rules 2 and 3 (docs/LONG-TEXTS.md 7.1): the room each file of a batch keeps for its caption is the rows the
     * caption is written in, every part with the block of the topic of the batch, in the room a part has after it: a
     * caption that one message of General holds takes two in a topic. Counted without the block, a text of ours sent
     * as the files copy stood 1 ms after the last row of such a caption, and was taken for one more row of it (7.6
     * rule 2). The batch counts them with its topic (GroupFileFloorTest).
     */
    @Test
    public void the_room_a_batch_keeps_for_its_caption_counts_its_rows_with_the_block_of_its_topic()
    {
        final String full = GroupWholeSendTest.repeat("a", AirGroupModel.COMPOSE_LIMIT_BYTES);
        assertEquals(1, AirGroupModel.textParts(full, full).size());
        assertEquals(2, AirGroupModel.textParts(full, full, TOPIC).size());
        assertEquals(1, groupCaptionRows(full, null));
        assertEquals(2, groupCaptionRows(full, TOPIC));
        final String cyrillic = GroupWholeSendTest.repeat(
                "\u0423\u0440\u043e\u043a \u0432 \u043f\u044f\u0442\u044c? ", 1200);
        for (final String caption : new String[]{"With its photo", "  With its photo \n", full + "b", cyrillic})
        {
            final String trimmed = caption.trim();
            assertEquals(caption.length() + " chars", AirGroupModel.textParts(trimmed, trimmed, TOPIC).size(),
                         groupCaptionRows(caption, TOPIC));
            assertEquals(caption.length() + " chars", AirGroupModel.textParts(trimmed, trimmed).size(),
                         groupCaptionRows(caption, null));
        }
        assertEquals(0, groupCaptionRows(null, TOPIC));
        assertEquals(0, groupCaptionRows(" \n ", TOPIC));
    }

    /** MediaSendPreviewHelper.groupCaptionRows with the topic of the batch, by reflection: this test came before it. */
    static int groupCaptionRows(final String caption, final String topic)
    {
        final Method method;
        try
        {
            method = MediaSendPreviewHelper.class.getDeclaredMethod("groupCaptionRows", String.class, String.class);
        }
        catch (NoSuchMethodException e)
        {
            throw new AssertionError("no MediaSendPreviewHelper.groupCaptionRows(caption, topic) (12.2 rule 2)");
        }
        method.setAccessible(true);
        try
        {
            return (int) method.invoke(null, caption, topic);
        }
        catch (ReflectiveOperationException e)
        {
            throw new AssertionError(e);
        }
    }
}
