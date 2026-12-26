package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (owner, 28.11): a file sent as a reply keeps the reply. Its header goes in a packet of its own, friend
 * lossless 191 and NGC 0x45, byte for byte as iOS and the desktop write and read them (the vectors of the shared
 * spec); a reply that comes before its file's row waits for it two minutes, at most 64 of them.
 */
public class HelperFileReplyTest
{
    private static final String HEADER = "[KQ|42|A1B2C3D4|1795867200000|Amina]\nSee you at five\n[KQ/end]\n";
    /** A name and words in Cyrillic, two bytes a letter in UTF-8. */
    private static final String NAME_CYRILLIC = "\u0421\u0430\u043c\u0438\u043d\u0430";
    private static final String QUOTE_CYRILLIC = "\u041d\u0430 \u043c\u0435\u0441\u0442\u0435";
    private static final String HEADER_CYRILLIC =
            "[KQ|7|0F0E0D0C|1795867260000|" + NAME_CYRILLIC + "]\n" + QUOTE_CYRILLIC + "\n[KQ/end]\n";
    /** 1795867200 seconds, 0x6B0AC240. */
    private static final long TIME = 1795867200L;
    private static final String FRIEND_VECTOR =
            "bf4b510102000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f6b0ac2405b4b517c34327c"
            + "41314232433344347c313739353836373230303030307c416d696e615d0a53656520796f7520617420666976650a5b4b"
            + "512f656e645d0a";
    private static final String GROUP_VECTOR =
            "667788113435014502000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f6b0ac2405b4b51"
            + "7c34327c41314232433344347c313739353836373230303030307c416d696e615d0a53656520796f7520617420666976"
            + "650a5b4b512f656e645d0a";
    private static final String FRIEND_VECTOR_CYRILLIC =
            "bf4b510102000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f6b0ac2405b4b517c377c30"
            + "463045304430437c313739353836373236303030307cd0a1d0b0d0bcd0b8d0bdd0b05d0ad09dd0b020d0bcd0b5d181d1"
            + "82d0b50a5b4b512f656e645d0a";
    private static final String FRIEND = "C397E117C397E117C397E117C397E117C397E117C397E117C397E117C397E117";
    private static final String MEMBER = "A1A2A3A4A5A6A7A8A9AAABACADAEAFB0B1B2B3B4B5B6B7B8B9BABBBCBDBEBFC0";
    private static final String GROUP = "0f1e2d3c4b5a69780f1e2d3c4b5a69780f1e2d3c4b5a69780f1e2d3c4b5a6978";

    @Test
    public void the_ids_stay_where_the_other_clients_look_for_them()
    {
        assertEquals(191, HelperFileReply.PKT_FILE_REPLY);
        assertEquals(0x45, HelperFileReply.NGC_PKT_FILE_REPLY);
        assertEquals(2, HelperFileReply.ANCHOR_FILE);
        assertEquals(1300, HelperFileReply.MAX_HEADER_BYTES);
        assertEquals(2L * 60L * 1000L, HelperFileReply.WAIT_MS);
        assertEquals(64, HelperFileReply.WAIT_MAX);
    }

    @Test
    public void the_header_is_the_one_of_a_text_reply_with_no_words()
    {
        assertEquals(HEADER, MessageReplyHelper.encode(meta(42L, "a1b2c3d4", 1795867200000L, "Amina",
                                                            "See you at five"), ""));
        assertEquals(62, HEADER.getBytes(StandardCharsets.UTF_8).length);
        assertEquals(HEADER_CYRILLIC, MessageReplyHelper.encode(meta(7L, "0F0E0D0C", 1795867260000L, NAME_CYRILLIC,
                                                                     QUOTE_CYRILLIC), ""));
        assertEquals(68, HEADER_CYRILLIC.getBytes(StandardCharsets.UTF_8).length);
        final MessageReplyHelper.ReplyMeta reply = HelperFileReply.replyOf(HEADER);
        assertNotNull(reply);
        assertEquals(42L, reply.localMessageId);
        assertEquals("Amina", reply.senderName);
        assertEquals("See you at five", reply.previewText);
    }

    @Test
    public void friend_packet_191_is_the_vector_byte_for_byte()
    {
        final byte[] packet = HelperFileReply.buildFriendPacket(fileId(), TIME, HEADER);
        assertEquals(103, packet.length);
        assertEquals(FRIEND_VECTOR, hex(packet));
        assertEquals(FRIEND_VECTOR_CYRILLIC,
                     hex(HelperFileReply.buildFriendPacket(fileId(), TIME, HEADER_CYRILLIC)));
        assertEquals(41 + 68, HelperFileReply.buildFriendPacket(fileId(), TIME, HEADER_CYRILLIC).length);
    }

    @Test
    public void group_packet_0x45_is_the_vector_byte_for_byte()
    {
        final byte[] packet = HelperFileReply.buildGroupPacket(fileId(), TIME, HEADER);
        assertEquals(107, packet.length);
        assertEquals(GROUP_VECTOR, hex(packet));
    }

    @Test
    public void the_vectors_read_back_as_the_file_the_time_and_the_header()
    {
        final HelperFileReply.Packet friend = HelperFileReply.readFriendPacket(unhex(FRIEND_VECTOR), 103);
        assertNotNull(friend);
        assertArrayEquals(fileId(), friend.fileId);
        assertEquals(TIME, friend.timeSec);
        assertEquals(HEADER, friend.header);
        final byte[] cyrillic = unhex(FRIEND_VECTOR_CYRILLIC);
        assertEquals(HEADER_CYRILLIC, HelperFileReply.readFriendPacket(cyrillic, cyrillic.length).header);
        final HelperFileReply.Packet group = HelperFileReply.readGroupPacket(unhex(GROUP_VECTOR), 107);
        assertNotNull(group);
        assertArrayEquals(fileId(), group.fileId);
        assertEquals(TIME, group.timeSec);
        assertEquals(HEADER, group.header);
        // The time is unsigned, 32 bits.
        final byte[] late = HelperFileReply.buildFriendPacket(fileId(), 0xFFFFFFFFL, HEADER);
        assertEquals(0xFFFFFFFFL, HelperFileReply.readFriendPacket(late, late.length).timeSec);
    }

    @Test
    public void a_header_that_is_no_reply_or_has_words_after_it_goes_neither_way()
    {
        for (final String header : new String[]{null, "", "hello", HEADER + "and words",
                                                "[KQ|v2|poll|42]\nquoted", "[KQ|m|ABCD1234:bilal][KQ/m]\n",
                                                TRIFAGlobals.TEXT_QUOTE_STRING_1 + "quoted"
                                                + TRIFAGlobals.TEXT_QUOTE_STRING_2})
        {
            assertNull(header, HelperFileReply.replyOf(header));
            assertNull(header, HelperFileReply.buildFriendPacket(fileId(), TIME, header));
            assertNull(header, HelperFileReply.buildGroupPacket(fileId(), TIME, header));
            if ((header != null) && !header.isEmpty())
            {
                final byte[] friend = concat(Arrays.copyOf(unhex(FRIEND_VECTOR), 41),
                                             header.getBytes(StandardCharsets.UTF_8));
                assertNull(header, HelperFileReply.readFriendPacket(friend, friend.length));
                final byte[] group = concat(Arrays.copyOf(unhex(GROUP_VECTOR), 45),
                                            header.getBytes(StandardCharsets.UTF_8));
                assertNull(header, HelperFileReply.readGroupPacket(group, group.length));
            }
        }
    }

    @Test
    public void a_header_without_its_footer_goes_neither_way()
    {
        // A text reply whose footer is missing is still a reply here (MessageReplyHelper.parse, as iOS); the header of
        // a file ends with "[KQ/end]" and the line break after it, exactly, as the desktop reads it, so that every
        // client takes the same packets.
        final String noFooter = "[KQ|42|A1B2C3D4|1795867200000|Amina]\nSee you at five\n";
        assertNotNull(MessageReplyHelper.parse(noFooter).reply);
        // The vectors without the footer: they end with the quote's line.
        final String footer = "5b4b512f656e645d0a";
        assertTrue(FRIEND_VECTOR.endsWith(footer) && GROUP_VECTOR.endsWith(footer));
        final byte[] friendVector = unhex(FRIEND_VECTOR.substring(0, FRIEND_VECTOR.length() - footer.length()));
        assertEquals(103 - 9, friendVector.length);
        assertNull(HelperFileReply.readFriendPacket(friendVector, friendVector.length));
        final byte[] groupVector = unhex(GROUP_VECTOR.substring(0, GROUP_VECTOR.length() - footer.length()));
        assertEquals(107 - 9, groupVector.length);
        assertNull(HelperFileReply.readGroupPacket(groupVector, groupVector.length));
        for (final String header : new String[]{noFooter, noFooter.trim(), HEADER.substring(0, HEADER.length() - 1),
                                                HEADER.replace("[KQ/end]\n", "[KQ/end]\r\n"),
                                                HEADER.replace("[KQ/end]\n", "[KQ/end]\n\n")})
        {
            assertNull(header, HelperFileReply.replyOf(header));
            assertNull(header, HelperFileReply.buildFriendPacket(fileId(), TIME, header));
            assertNull(header, HelperFileReply.buildGroupPacket(fileId(), TIME, header));
            final byte[] friend = concat(Arrays.copyOf(unhex(FRIEND_VECTOR), 41),
                                         header.getBytes(StandardCharsets.UTF_8));
            assertNull(header, HelperFileReply.readFriendPacket(friend, friend.length));
            final byte[] group = concat(Arrays.copyOf(unhex(GROUP_VECTOR), 45),
                                        header.getBytes(StandardCharsets.UTF_8));
            assertNull(header, HelperFileReply.readGroupPacket(group, group.length));
        }
    }

    @Test
    public void a_header_over_1300_bytes_goes_neither_way()
    {
        final StringBuilder preview = new StringBuilder();
        while (preview.length() < 1300)
        {
            preview.append("quoted ");
        }
        // Written by hand: encode() shortens the preview it is given.
        final String longHeader = "[KQ|42|A1B2C3D4|1795867200000|Amina]\n" + preview + "\n[KQ/end]\n";
        assertTrue(longHeader.getBytes(StandardCharsets.UTF_8).length > 1300);
        assertNull(HelperFileReply.buildFriendPacket(fileId(), TIME, longHeader));
        assertNull(HelperFileReply.buildGroupPacket(fileId(), TIME, longHeader));
        final byte[] friend = concat(Arrays.copyOf(unhex(FRIEND_VECTOR), 41),
                                     longHeader.getBytes(StandardCharsets.UTF_8));
        assertNull(HelperFileReply.readFriendPacket(friend, friend.length));
        final byte[] group = concat(Arrays.copyOf(unhex(GROUP_VECTOR), 45),
                                    longHeader.getBytes(StandardCharsets.UTF_8));
        assertNull(HelperFileReply.readGroupPacket(group, group.length));
    }

    @Test
    public void another_id_magic_version_anchor_or_length_is_dropped()
    {
        final int[] friendBytes = {0, 1, 2, 3, 4};
        for (final int at : friendBytes)
        {
            final byte[] packet = unhex(FRIEND_VECTOR);
            packet[at] = (byte) (packet[at] + 1);
            assertNull("byte " + at, HelperFileReply.readFriendPacket(packet, packet.length));
        }
        final int[] groupBytes = {0, 1, 2, 3, 4, 5, 6, 7, 8};
        for (final int at : groupBytes)
        {
            final byte[] packet = unhex(GROUP_VECTOR);
            packet[at] = (byte) (packet[at] + 1);
            assertNull("byte " + at, HelperFileReply.readGroupPacket(packet, packet.length));
        }
        // Anchor 1 would be a message: this version anchors on a file only.
        final byte[] onMessage = unhex(FRIEND_VECTOR);
        onMessage[4] = 1;
        assertNull(HelperFileReply.readFriendPacket(onMessage, onMessage.length));
        // No header, a length past the bytes, nothing at all.
        final byte[] friend = unhex(FRIEND_VECTOR);
        assertNull(HelperFileReply.readFriendPacket(friend, 41));
        assertNull(HelperFileReply.readFriendPacket(friend, friend.length + 1));
        assertNull(HelperFileReply.readFriendPacket(null, 0));
        final byte[] group = unhex(GROUP_VECTOR);
        assertNull(HelperFileReply.readGroupPacket(group, 45));
        assertNull(HelperFileReply.readGroupPacket(group, group.length + 1));
        assertNull(HelperFileReply.readGroupPacket(null, 0));
        // A file id of 32 bytes only.
        assertNull(HelperFileReply.buildFriendPacket(Arrays.copyOf(fileId(), 31), TIME, HEADER));
        assertNull(HelperFileReply.buildGroupPacket(null, TIME, HEADER));
    }

    @Test
    public void a_reply_waits_two_minutes_for_its_file()
    {
        final HelperFileReply.WaitingReplies waiting = new HelperFileReply.WaitingReplies(64, 120_000L);
        waiting.put("a", HEADER, 1_000L);
        assertEquals(1, waiting.size(1_000L));
        assertEquals(HEADER, waiting.take("a", 121_000L));
        // Taken once only.
        assertNull(waiting.take("a", 121_000L));
        waiting.put("b", HEADER, 1_000L);
        assertNull(waiting.take("b", 121_001L));
        waiting.put("c", HEADER, 1_000L);
        assertEquals(0, waiting.size(121_001L));
    }

    @Test
    public void at_most_64_replies_wait_and_the_oldest_goes_first()
    {
        final HelperFileReply.WaitingReplies waiting = new HelperFileReply.WaitingReplies(64, 120_000L);
        for (int i = 0; i < 64; i++)
        {
            waiting.put("file" + i, HEADER + i, 1_000L + i);
        }
        // The first one comes again: it waits anew, as the newest.
        waiting.put("file0", HEADER, 2_000L);
        waiting.put("file64", HEADER, 2_001L);
        assertEquals(64, waiting.size(2_001L));
        assertNull(waiting.take("file1", 2_001L));
        assertEquals(HEADER, waiting.take("file0", 2_001L));
        assertEquals(HEADER + 2, waiting.take("file2", 2_001L));
        assertEquals(HEADER, waiting.take("file64", 2_001L));
    }

    @Test
    public void the_row_of_their_file_takes_the_reply_that_came_before_it()
    {
        final String id = "000102030405060708090A0B0C0D0E0F101112131415161718191A1B1C1D1E1F";
        HelperFileReply.WAITING.put(HelperFileReply.directKey(FRIEND, id), HEADER, HelperFileReply.nowMs());
        // Not a file of ours, not a text, not a row that answers something already.
        final Message ours = fileOf(FRIEND, id.toLowerCase(java.util.Locale.ROOT), 1);
        HelperFileReply.consumeWaitingDirect(ours);
        assertNull(ours.reply_header);
        final Message text = fileOf(FRIEND, id, 0);
        text.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        HelperFileReply.consumeWaitingDirect(text);
        assertNull(text.reply_header);
        final Message theirs = fileOf(FRIEND.toLowerCase(java.util.Locale.ROOT), id.toLowerCase(java.util.Locale.ROOT),
                                      0);
        HelperFileReply.consumeWaitingDirect(theirs);
        assertEquals(HEADER, theirs.reply_header);
        final Message again = fileOf(FRIEND, id, 0);
        HelperFileReply.consumeWaitingDirect(again);
        assertNull(again.reply_header);

        HelperFileReply.WAITING.put(HelperFileReply.groupKey(GROUP.toUpperCase(java.util.Locale.ROOT), MEMBER, id),
                                    HEADER, HelperFileReply.nowMs());
        final GroupMessage another = groupFileOf(GROUP, "B1B2" + MEMBER.substring(4), id);
        HelperFileReply.consumeWaitingGroup(another);
        assertNull(another.reply_header);
        final GroupMessage member = groupFileOf(GROUP, MEMBER, id);
        HelperFileReply.consumeWaitingGroup(member);
        assertEquals(HEADER, member.reply_header);
    }

    @Test
    public void the_reply_has_its_column_on_both_tables_from_schema_step_10248() throws Exception
    {
        final String main = code("trifa/MainActivity.java");
        final Matcher version = Pattern.compile("ORMA_CURRENT_DB_SCHEMA_VERSION\\s*=\\s*(\\d+)\\s*;").matcher(main);
        assertTrue(version.find());
        assertTrue(Integer.parseInt(version.group(1)) >= 10248);
        final String step = bare(body(body(main, "upgrade_db_schema_do("), "if (new_version == 10248)"));
        assertTrue(step, step.contains("run_multi_sql(\"ALTERTABLEMessageADDCOLUMNreply_headerTEXT\");"));
        assertTrue(step, step.contains("run_multi_sql(\"ALTERTABLEGroupMessageADDCOLUMNreply_headerTEXT\");"));
        for (final String table : new String[]{"Message", "GroupMessage"})
        {
            final String sorm = code("sorm/" + table + ".java");
            final String insert = bare(body(sorm, "public long insert()"));
            final Matcher bind = Pattern.compile("insert_pstmt\\.setString\\((\\d+),this\\.reply_header\\);")
                                        .matcher(insert);
            assertTrue(table, bind.find());
            assertTrue(table, insert.contains("+\",reply_header\"") && insert.contains("+\",?" + bind.group(1) + "\""));
            final String all = bare(sorm);
            assertTrue(table, all.contains("out.reply_header=rs.getString(\"reply_header\");"));
            assertTrue(table, bare(body(sorm, "static " + table + " deep_copy(" + table + " in)"))
                    .contains("out.reply_header=in.reply_header;"));
            assertTrue(table, all.contains("public" + table + "reply_header(Stringreply_header)"));
        }
    }

    @Test
    public void the_packets_go_and_come_where_the_files_do() throws Exception
    {
        final String main = code("trifa/MainActivity.java");
        assertTrue(main.contains("tox_callback_friend_lossless_packet_per_pktid(HelperFileReply.PKT_FILE_REPLY);"));
        assertTrue(main.contains("else if (data[0] == (byte) HelperFileReply.PKT_FILE_REPLY)"));
        assertEquals(1, count(main, "HelperFileReply.handleIncomingFriendPacket(friend_number, data, (int) length);"));
        // To the group and to us alone.
        assertEquals(2, count(main,
                              "HelperFileReply.handleIncomingGroupPacket(group_number, peer_id, data, (int) length);"));

        // Ours: after each offer, after the live packet, after each BEGIN to a member.
        final String offer = body(code("trifa/HelperFiletransfer.java"), "static void start_outgoing_ft(Message m)");
        assertTrue(offer.indexOf("HelperFileReply.sendForOfferedFile(friendNum, m, file_id_buffer_hex);")
                   > offer.indexOf("outgoing_offered_at.put(m.id, System.currentTimeMillis());"));
        final String group = code("trifa/HelperGroup.java");
        final String live = body(group, "static void send_group_image(");
        assertTrue(live.indexOf("HelperFileReply.sendToGroup(groupNum, g);")
                   > live.indexOf("NgcGroupFileTransfer.spendPace(data_length, members.length, overRelay);"));
        assertEquals(2, count(code("trifa/NgcGroupFileTransfer.java"),
                              "HelperFileReply.sendToMember(groupNum, peerId, g);"));

        // Theirs: a reply that came first is taken as the row is written.
        final String insertGroup = body(group, "static long insert_into_group_message_db(");
        assertTrue(insertGroup.indexOf("HelperFileReply.consumeWaitingGroup(m);")
                   < insertGroup.indexOf("orma.insertIntoGroupMessage(m)"));
        final String insertDirect = body(code("trifa/HelperMessage.java"), "static long insert_into_message_db(");
        assertTrue(insertDirect.indexOf("HelperFileReply.consumeWaitingDirect(m);") >= 0);
        assertTrue(insertDirect.indexOf("HelperFileReply.consumeWaitingDirect(m);")
                   < insertDirect.indexOf("orma.insertIntoMessage(m)"));

        // The bar's reply goes on our row as it is made, on every way a file is sent.
        assertEquals(2, count(code("trifa/MessageListActivity.java"),
                              "m.reply_header = HelperFileReply.takeForDirectFile(m.tox_friendpubkey);"));
        // KHANDAQ (task 14): Saved Messages takes it once its copy is there, or, for a file picked there and copied off
        // the main thread (sendPickedFile), as the send is made; the row gets the one taken.
        final String saved = code("trifa/FavoritesChatHelper.java");
        assertEquals(1, count(saved, "m.reply_header = reply;"));
        assertEquals(1, count(saved, "() -> HelperFileReply.takeForDirectFile(CHAT_ID));"));
        assertEquals(1, count(saved, "final String reply = HelperFileReply.takeForDirectFile(CHAT_ID);"));
        assertEquals(1, count(code("trifa/GroupMessageListActivity.java"),
                              "m.reply_header = (reply == null) ? null : reply.take();"));
    }

    @Test
    public void a_send_takes_the_reply_once_and_its_first_row_gets_it()
    {
        // The first row of the send takes the header; the rows after it, and a send with none, take nothing.
        final HelperFileReply.SendReply reply = new HelperFileReply.SendReply(HEADER);
        assertEquals(HEADER, reply.take());
        assertNull(reply.take());
        assertNull(new HelperFileReply.SendReply(null).take());

        // 1:1: what a send took as it started goes to the first of its rows, whenever it is written, the key
        // compared whatever its case; the second row finds nothing.
        final HelperFileReply.SendReply direct = HelperFileReply.startDirectSend(FRIEND, HEADER);
        assertNotNull(direct);
        assertEquals(HEADER, HelperFileReply.takeStartedDirectSend(FRIEND.toLowerCase(java.util.Locale.ROOT)));
        assertNull(HelperFileReply.takeStartedDirectSend(FRIEND));
        HelperFileReply.endDirectSend(FRIEND, direct);
        // One none of its files took ends with its send: a later file does not take it.
        final HelperFileReply.SendReply unused = HelperFileReply.startDirectSend(FRIEND, HEADER);
        HelperFileReply.endDirectSend(FRIEND, unused);
        assertNull(HelperFileReply.takeStartedDirectSend(FRIEND));
        // The end of an older send leaves a newer one alone.
        final HelperFileReply.SendReply older = HelperFileReply.startDirectSend(FRIEND, HEADER);
        final HelperFileReply.SendReply newer = HelperFileReply.startDirectSend(FRIEND, HEADER_CYRILLIC);
        HelperFileReply.endDirectSend(FRIEND, older);
        assertEquals(HEADER_CYRILLIC, HelperFileReply.takeStartedDirectSend(FRIEND));
        HelperFileReply.endDirectSend(FRIEND, newer);
        assertNull(HelperFileReply.startDirectSend(FRIEND, null));
        assertNull(HelperFileReply.startDirectSend(null, HEADER));
        assertNull(HelperFileReply.takeStartedDirectSend(null));
    }

    @Test
    public void the_reply_is_taken_when_the_send_is_confirmed_not_after_the_copy() throws Exception
    {
        // A group: where the send is confirmed, on the thread that confirms it, before the staging thread copies the
        // files; the first file of the batch that writes its row takes it from there.
        final String queue = bare(code("trifa/OutgoingAttachmentQueue.java"));
        // The batch's body sits in the overload that also takes a media album's plan (owner task 4) and the topic a
        // forward goes into (GRP-16).
        final String enqueue = body(queue, "staticvoidenqueueGroupUris(finalContextcontext,finalList<Uri>uris,"
                                           + "finalStringgroupId,finalbooleanactivityPeer,finalStringcaption,"
                                           + "finalMediaAlbum.Planalbum,@NullablefinalRunnablewhenCaptionWent,"
                                           + "@NullablefinalStringtopic)");
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.4): with the topic the send goes into (forGroupFile).
        final int taken = enqueue.indexOf("activityPeer?HelperFileReply.forGroupFile(groupId)");
        assertTrue(taken >= 0);
        assertTrue(taken < enqueue.indexOf("GROUP_STAGE_EXEC.execute("));
        assertTrue(enqueue.contains("stageGroupBatch(appContext,uris,groupId,activityPeer,key,caption,reply,album,"
                                    + "released)"));
        assertTrue(body(queue, "privatestaticvoidstageGroupBatch(")
                .contains("add_attachment_from_uri(appContext,uri,groupId,activityPeer,false,reply)"));

        final String group = bare(code("trifa/GroupMessageListActivity.java"));
        final String row = body(group, "booleanuse_file_size_manual,finalbooleanstartTransferImmediately,"
                                       + "@NullablefinalHelperFileReply.SendReplyreply)");
        assertTrue(row.indexOf("m.reply_header=(reply==null)?null:reply.take();")
                   > row.indexOf("copy_outgoing_file_to_sdcard_dir("));
        assertFalse(row.contains("takeForGroupFile"));
        assertFalse(row.contains("forGroupFile"));
        // A document picked in the chat: on the UI thread, before the thread that copies it starts.
        final String document = body(group, "staticvoidadd_attachment_ngc(");
        assertTrue(document.indexOf("HelperFileReply.forGroupFile(groupid_local)")
                   < document.indexOf("finalThreadt=newThread()"));
        assertTrue(document.contains("activity_group_num,false,true,reply);"));
        // A voice note: before its copy, with the group it goes to.
        final String voice = body(group, "staticvoidsend_group_voice_recording_file(");
        assertTrue(voice.indexOf("HelperFileReply.forGroupFile(groupid)") < voice.indexOf("add_outgoing_file("));
        // KHANDAQ (task 26): and a circle, as a voice note, before its copy (circle_host).
        final String circle = body(group, "finalCircleRecorder.Hostcircle_host=newCircleRecorder.Host(");
        assertTrue(circle.indexOf("HelperFileReply.forGroupFile(groupid)") < circle.indexOf("add_outgoing_file("));
        assertEquals(4, count(group, "HelperFileReply.forGroupFile(") + count(queue, "HelperFileReply.forGroupFile("));
        assertEquals(0, count(group, "HelperFileReply.takeForGroupFile(")
                        + count(queue, "HelperFileReply.takeForGroupFile("));

        // 1:1 with a caption: as the send starts, before its files are dispatched (a dispatch from another thread
        // writes their rows later); the caption composed after them goes plain.
        final String confirmed = body(bare(code("trifa/MediaSendPreviewHelper.java")),
                                      "staticvoidsendConfirmedMedia(");
        final int started = confirmed.indexOf("HelperFileReply.startDirectSend(pk)");
        assertTrue(started >= 0);
        assertTrue(started < confirmed.indexOf("dispatchAttachments("));
        assertTrue(confirmed.indexOf("HelperFileReply.endDirectSend(pk,reply)")
                   > confirmed.indexOf("dispatchAttachments("));
        assertFalse(confirmed.contains("composeOutgoingText"));
    }

    @Test
    public void every_file_entry_has_the_quote_over_its_body() throws Exception
    {
        for (final String layout : new String[]{"message_list_ft_incoming", "message_list_ft_incoming_compact",
                                                "message_list_ft_outgoing", "message_list_ft_outgoing_compact",
                                                "message_group_list_ft_incoming",
                                                "message_group_list_ft_incoming_compact"})
        {
            final String xml = read("res/layout/" + layout + ".xml");
            final int quote = xml.indexOf("<include layout=\"@layout/chat_message_reply_quote\" />");
            assertTrue(layout, quote > 0);
            assertTrue(layout, quote < xml.indexOf("android:id=\"@+id/air_file_frame\""));
        }
        final String entry = code("trifa/AirFileEntry.java");
        assertEquals(2, count(entry, "HelperFileReply.replyOf(m.reply_header)"));
        // KHANDAQ (01.12.2026, #102): in the colours of its bubble.
        // KHANDAQ (X-6, docs/TEXT-FORMATTING.md section 7): a chat with a person, then a group.
        assertTrue(entry.contains("bindQuote(itemRoot, reply, AirTranscript.fillOf(m), false,"
                                  + " HelperReply::scrollToReplyTargetInDirectChat);"));
        assertTrue(entry.contains("bindQuote(itemRoot, reply, fill, true, HelperReply::scrollToReplyTargetInGroupChat);"));
        assertEquals(2, count(entry, "HelperReply.markDeletedTarget(reply, m);"));
    }

    // ---- helpers ----

    private static MessageReplyHelper.ReplyMeta meta(final long id, final String tail, final long time,
                                                     final String name, final String preview)
    {
        final MessageReplyHelper.ReplyMeta meta = new MessageReplyHelper.ReplyMeta();
        meta.localMessageId = id;
        meta.senderPubkeyTail = tail;
        meta.sortTimestampMs = time;
        meta.senderName = name;
        meta.previewText = preview;
        return meta;
    }

    private static Message fileOf(final String friend, final String id, final int direction)
    {
        final Message m = new Message();
        m.direction = direction;
        m.tox_friendpubkey = friend;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        m.ft_id_anchor_hex = id;
        return m;
    }

    private static GroupMessage groupFileOf(final String group, final String sender, final String id)
    {
        final GroupMessage m = new GroupMessage();
        m.direction = 0;
        m.group_identifier = group;
        m.tox_group_peer_pubkey = sender;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        m.msg_id_hash = id;
        return m;
    }

    private static byte[] fileId()
    {
        final byte[] id = new byte[32];
        for (int i = 0; i < id.length; i++)
        {
            id[i] = (byte) i;
        }
        return id;
    }

    private static String hex(final byte[] bytes)
    {
        final StringBuilder out = new StringBuilder(bytes.length * 2);
        for (final byte b : bytes)
        {
            out.append(String.format("%02x", b & 0xff));
        }
        return out.toString();
    }

    private static byte[] unhex(final String hex)
    {
        final byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++)
        {
            out[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }

    private static byte[] concat(final byte[]... parts)
    {
        int length = 0;
        for (final byte[] part : parts)
        {
            length += part.length;
        }
        final byte[] out = new byte[length];
        int at = 0;
        for (final byte[] part : parts)
        {
            System.arraycopy(part, 0, out, at, part.length);
            at += part.length;
        }
        return out;
    }

    private static int count(final String text, final String what)
    {
        int n = 0;
        for (int at = text.indexOf(what); at >= 0; at = text.indexOf(what, at + what.length()))
        {
            n++;
        }
        return n;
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

    private static String code(final String path) throws java.io.IOException
    {
        return AntispamOnRequestTest.code(read("java/com/zoffcc/applications/" + path));
    }

    private static String read(final String path) throws java.io.IOException
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"src/main/", "app/src/main/"})
        {
            final java.io.File file = new java.io.File(root + path);
            if (file.isFile())
            {
                return new String(java.nio.file.Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            }
        }
        throw new AssertionError(path + " not found from " + new java.io.File("").getAbsolutePath());
    }
}
