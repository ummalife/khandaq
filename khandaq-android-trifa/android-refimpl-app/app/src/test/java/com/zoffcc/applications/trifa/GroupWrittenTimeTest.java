package com.zoffcc.applications.trifa;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zoffcc.applications.sorm.GroupMessage;

import org.junit.After;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (MSG-35, docs/MESSAGE-TIME-AND-EDITS.md section 2.5, version 6): a text of a group that waited on its
 * author's device says when it was written, in the packet 02 69; a member dates it by that time, never later than it
 * came. The cases are the {@code written} ones of tools/message-time-edit.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GroupWrittenTimeTest
{
    private static final String VECTORS = "../../../tools/message-time-edit/time_edit_vectors.json";
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String GROUP = "5d3b7e7f4a1c2b9e8d0f6a5c4b3a29181716151413121110a0b0c0d0e0f00102";
    private static final String AUTHOR = "D".repeat(64);
    private static JsonObject vectors;
    private static JsonObject written;

    @BeforeClass
    public static void readVectors() throws Exception
    {
        final File file = new File(VECTORS);
        assertTrue(file.getAbsolutePath(), file.isFile());
        vectors = JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                            .getAsJsonObject();
        written = vectors.getAsJsonObject("cases").getAsJsonObject("written");
    }

    @After
    public void engineBack()
    {
        GroupWrittenTime.useForTest(null, null);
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

    private static String hex(final byte[] b)
    {
        final StringBuilder s = new StringBuilder();
        for (final byte x : b)
        {
            s.append(String.format(Locale.ROOT, "%02X", x));
        }
        return s.toString();
    }

    /** A member's live text as the receive path stores it: sent and came are both when it came. */
    private static GroupMessage theirText(final String author, final String messageId, final long arrivedMs)
    {
        final GroupMessage m = new GroupMessage();
        m.direction = 0;
        m.private_message = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.group_identifier = GROUP;
        m.tox_group_peer_pubkey = author.toUpperCase(Locale.ROOT);
        m.message_id_tox = messageId.toLowerCase(Locale.ROOT);
        m.sent_timestamp = arrivedMs;
        m.rcvd_timestamp = arrivedMs;
        return m;
    }

    private static void assertShown(final String name, final long shown, final GroupMessage m)
    {
        final boolean ours = m.direction == 1;
        assertEquals(name, shown, MessageClock.shownMs(m));
        assertEquals(name, shown, HelperGeneric.group_message_time_ms(m, ours));
        assertEquals(name, shown, AirRepository.shownMs(m));
        assertEquals(name, shown, HelperReply.replyDate(m));
    }

    @Test
    public void the_numbers_are_the_contracts()
    {
        final JsonObject n = vectors.getAsJsonObject("written");
        assertEquals(n.get("waitMs").getAsLong(), GroupWrittenTime.WAIT_MS);
        assertEquals(n.get("holdMs").getAsLong(), GroupWrittenTime.HOLD_MS);
        assertEquals(n.get("held").getAsInt(), GroupWrittenTime.HELD_MOST);
        assertEquals(n.get("oldestMs").getAsLong(), GroupWrittenTime.OLDEST_MS);
        assertEquals(n.get("length").getAsInt(), GroupWrittenTime.LENGTH);
    }

    @Test
    public void the_packet_is_written_and_read_byte_for_byte()
    {
        int cases = 0;
        for (final JsonElement e : written.getAsJsonArray("packet"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String name = c.get("name").getAsString();
            final JsonObject fields = c.getAsJsonObject("fields");
            final long id = Long.parseLong(fields.get("anchorId").getAsString(), 16);
            final long writtenMs = fields.get("writtenMs").getAsLong();
            final byte[] packet = GroupWrittenTime.packet(id, writtenMs);
            assertEquals(name, c.get("hex").getAsString(), hex(packet));
            final byte[] data = unhex(c.get("hex").getAsString());
            assertTrue(name, GroupWrittenTime.isWritten(data, data.length));
            final GroupWrittenTime.Written read = GroupWrittenTime.read(data, data.length);
            assertNotNull(name, read);
            final JsonObject expect = c.getAsJsonObject("read");
            assertEquals(name, expect.get("anchorId").getAsString().toLowerCase(Locale.ROOT), read.messageIdHex);
            assertEquals(name, expect.get("writtenMs").getAsLong(), read.writtenMs);
            cases++;
        }
        assertEquals(2, cases);
    }

    @Test
    public void a_reader_drops_what_the_contract_drops()
    {
        int cases = 0;
        for (final JsonElement e : written.getAsJsonArray("drops"))
        {
            final JsonObject c = e.getAsJsonObject();
            final byte[] data = unhex(c.get("hex").getAsString());
            assertNull(c.get("name").getAsString() + ": " + c.get("why").getAsString(),
                       GroupWrittenTime.read(data, data.length));
            cases++;
        }
        assertEquals(8, cases);
    }

    @Test
    public void a_text_of_ours_says_when_it_was_written_when_it_went_more_than_10_s_after()
    {
        int cases = 0;
        for (final JsonElement e : written.getAsJsonArray("goes"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String name = c.get("name").getAsString();
            final long writtenMs = c.getAsJsonObject("facts").get("writtenMs").getAsLong();
            final long wentMs = c.getAsJsonObject("facts").get("wentMs").getAsLong();
            final boolean goes = c.getAsJsonObject("expect").get("goes").getAsBoolean();
            assertEquals(name, goes, GroupWrittenTime.goes(writtenMs, wentMs));
            // What goes to the group, right after the text: its packet, or nothing.
            final List<byte[]> sent = new ArrayList<>();
            GroupWrittenTime.useForTest(null, (groupId, packet) -> sent.add(packet));
            GroupWrittenTime.afterText(GROUP, 0x0A1B2C3DL, writtenMs, wentMs);
            assertEquals(name, goes ? 1 : 0, sent.size());
            if (goes)
            {
                assertArrayEquals(name, GroupWrittenTime.packet(0x0A1B2C3DL, writtenMs), sent.get(0));
            }
            cases++;
        }
        assertEquals(6, cases);
        // A text that toxcore did not take (it waits, or failed) has no id: nothing goes for it.
        final List<byte[]> sent = new ArrayList<>();
        GroupWrittenTime.useForTest(null, (groupId, packet) -> sent.add(packet));
        GroupWrittenTime.afterText(GROUP, HelperGroup.GROUP_SEND_QUEUE_WHEN_UNCONNECTED, 1_000L, 1_000_000L);
        GroupWrittenTime.afterText(GROUP, 0L, 1_000L, 1_000_000L);
        assertTrue(sent.isEmpty());
    }

    @Test
    public void a_text_of_theirs_takes_its_authors_time_and_no_other()
    {
        int cases = 0;
        for (final JsonElement e : written.getAsJsonArray("takes"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String name = c.get("name").getAsString();
            final JsonObject f = c.getAsJsonObject("facts");
            final JsonObject expect = c.getAsJsonObject("expect");
            final GroupMessage row = theirText(f.get("authorKey").getAsString(), f.get("messageId").getAsString(),
                                               f.get("arrivedMs").getAsLong());
            if (!f.get("sentMs").isJsonNull())
            {
                // A row of the history: its record says its time.
                row.was_synced = true;
                row.sent_timestamp = f.get("sentMs").getAsLong();
            }
            final GroupWrittenTime.Written packet = new GroupWrittenTime.Written(
                    f.get("anchorId").getAsString().toLowerCase(Locale.ROOT), f.get("writtenMs").getAsLong());
            // As the receive path does: the text of the packet's sender, by the anchor's id; taken or not.
            final List<GroupMessage> dated = new ArrayList<>();
            GroupWrittenTime.useForTest(new GroupWrittenTime.Rows()
            {
                @Override
                public GroupMessage theirText(final String groupId, final String author, final String messageIdHex)
                {
                    return row;
                }

                @Override
                public void written(final GroupMessage r, final long writtenMs)
                {
                    r.written_timestamp = writtenMs;
                    dated.add(r);
                }
            }, (groupId, p) -> true);
            GroupWrittenTime.take(GROUP, f.get("fromKey").getAsString(), packet, f.get("arrivedMs").getAsLong());
            assertEquals(name, expect.get("taken").getAsBoolean(), !dated.isEmpty());
            assertShown(name, expect.get("shownMs").getAsLong(), row);
            // A second packet for the same text changes nothing.
            GroupWrittenTime.take(GROUP, f.get("fromKey").getAsString(),
                                  new GroupWrittenTime.Written(packet.messageIdHex, packet.writtenMs - 60_000L),
                                  f.get("arrivedMs").getAsLong());
            assertShown(name + " (again)", expect.get("shownMs").getAsLong(), row);
            assertTrue(name, dated.size() <= 1);
            cases++;
        }
        assertEquals(8, cases);
    }

    @Test
    public void the_moments_of_texts_that_waited()
    {
        int cases = 0;
        for (final JsonElement e : written.getAsJsonArray("shown"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String name = c.get("name").getAsString();
            final JsonObject f = c.getAsJsonObject("facts");
            assertEquals(name, "group", f.get("chat").getAsString());
            assertEquals(name, "text", f.get("kind").getAsString());
            final boolean ours = f.get("ours").getAsBoolean();
            final long shown = c.getAsJsonObject("expect").get("shownMs").getAsLong();
            final GroupMessage m;
            if (ours)
            {
                // Ours: its row is dated when it was written, as the queue keeps it.
                m = theirText(AUTHOR, "0a1b2c3d", f.get("sentMs").getAsLong());
                m.direction = 1;
            }
            else if (name.startsWith("s21 "))
            {
                // s21: the record of a member that dated it by its 02 69 (its sentMs), as a newcomer stores it.
                m = theirText(AUTHOR, "0a1b2c3d", f.get("arrivedMs").getAsLong());
                m.was_synced = true;
                m.sent_timestamp = f.get("sentMs").getAsLong();
            }
            else
            {
                // A member's live text; its sentMs is the written of its 02 69, none for an author that sends none.
                m = theirText(AUTHOR, "0a1b2c3d", f.get("arrivedMs").getAsLong());
                if (!f.get("sentMs").isJsonNull())
                {
                    m.written_timestamp = f.get("sentMs").getAsLong();
                }
            }
            assertShown(name, shown, m);
            cases++;
        }
        assertEquals(5, cases);
    }

    @Test
    public void a_member_serves_a_text_with_the_time_it_dates_it_by()
    {
        final long writtenMs = 1_797_262_380_000L;
        final long came = writtenMs + 3 * 60_000L;
        final GroupMessage dated = theirText(AUTHOR, "0a1b2c3d", came);
        dated.written_timestamp = writtenMs;
        assertEquals(writtenMs, MessageClock.recordMs(dated));
        // Its clock ahead: the moment it dates the text by, when it came.
        dated.written_timestamp = came + 60_000L;
        assertEquals(came, MessageClock.recordMs(dated));
        // Every other row as before: its sent.
        final GroupMessage live = theirText(AUTHOR, "0a1b2c3e", came);
        assertEquals(came, MessageClock.recordMs(live));
        final GroupMessage ours = theirText(AUTHOR, "0a1b2c3f", writtenMs);
        ours.direction = 1;
        assertEquals(writtenMs, MessageClock.recordMs(ours));
    }

    @Test
    public void a_packet_before_its_text_waits_60_s_then_is_dropped_and_the_waiting_never_grows()
    {
        final long t0 = 1_797_262_380_000L;
        final long writtenMs = t0 - 3 * 60_000L;
        GroupWrittenTime.useForTest(new GroupWrittenTime.Rows()
        {
            @Override
            public GroupMessage theirText(final String groupId, final String author, final String messageIdHex)
            {
                // The text has not come.
                return null;
            }

            @Override
            public void written(final GroupMessage row, final long w)
            {
                throw new AssertionError("no row to date");
            }
        }, (groupId, p) -> true);
        // Its text comes 30 s later: dated by the packet as it is stored.
        GroupWrittenTime.take(GROUP, AUTHOR, new GroupWrittenTime.Written("0a1b2c3d", writtenMs), t0);
        assertEquals(1, GroupWrittenTime.held());
        final GroupMessage soon = theirText(AUTHOR, "0a1b2c3d", t0 + 30_000L);
        GroupWrittenTime.beforeInsert(soon, t0 + 30_000L);
        assertEquals(writtenMs, soon.written_timestamp);
        assertEquals(writtenMs, MessageClock.shownMs(soon));
        assertEquals(0, GroupWrittenTime.held());
        // Another member's text of the same id takes nothing of it.
        GroupWrittenTime.take(GROUP, AUTHOR, new GroupWrittenTime.Written("0a1b2c3e", writtenMs), t0);
        final GroupMessage other = theirText("C".repeat(64), "0a1b2c3e", t0 + 1_000L);
        GroupWrittenTime.beforeInsert(other, t0 + 1_000L);
        assertEquals(0L, other.written_timestamp);
        assertEquals(1, GroupWrittenTime.held());
        // The text never came within 60 s: the packet is dropped, and its text, should it come after, says nothing.
        final GroupMessage late = theirText(AUTHOR, "0a1b2c3e", t0 + 60_001L);
        GroupWrittenTime.beforeInsert(late, t0 + 60_001L);
        assertEquals(0L, late.written_timestamp);
        assertEquals(t0 + 60_001L, MessageClock.shownMs(late));
        assertEquals(0, GroupWrittenTime.held());
        // A flood of packets for texts that never come: at most 64 wait in a group, and none once 60 s passed.
        for (int i = 0; i < 1000; i++)
        {
            final String id = String.format(Locale.ROOT, "%08x", 0x10000 + i);
            GroupWrittenTime.take(GROUP, AUTHOR, new GroupWrittenTime.Written(id, writtenMs), t0 + 100_000L);
        }
        assertEquals(GroupWrittenTime.HELD_MOST, GroupWrittenTime.held());
        GroupWrittenTime.take(GROUP.replace('5', '6'), AUTHOR, new GroupWrittenTime.Written("0a1b2c3d", writtenMs),
                              t0 + 100_000L + GroupWrittenTime.HOLD_MS + 1L);
        assertEquals(1, GroupWrittenTime.held());
    }

    @Test
    public void the_paths_take_it()
    {
        final String main = bare(read(JAVA + "MainActivity.java"));
        final String packets = body(main, "staticvoidandroid_tox_callback_group_custom_packet_cb_method(");
        assertTrue(packets.contains("if(GroupWrittenTime.isWritten(data,length)){"
                                    + "GroupWrittenTime.onPacket(group_number,peer_id,data,length);return;}"));
        // After the check of muted or kicked members, as the end of auto-delete.
        assertTrue(packets.indexOf("is_group_muted_or_kicked_peer(group_number,peer_id)")
                   < packets.indexOf("GroupWrittenTime.isWritten("));
        final String group = bare(read(JAVA + "HelperGroup.java"));
        final String insert = body(group, "staticlonginsert_into_group_message_db(finalGroupMessagem,");
        assertTrue(insert.indexOf("GroupWrittenTime.beforeInsert(m,System.currentTimeMillis());")
                   < insert.indexOf("longrow_id=orma.insertIntoGroupMessage(m);"));
        assertTrue(insert.contains("GroupWrittenTime.beforeInsert(m,System.currentTimeMillis());"));
        // KHANDAQ (task 50): each part of a message that waited, as it went, dated as its row.
        final String went = body(group, "privatestaticvoidpending_part_went(");
        assertTrue(went.indexOf("finallongsent_timestamp=row.sent_timestamp+index;")
                   < went.indexOf("GroupWrittenTime.afterText(group_identifier,message_id,sent_timestamp,"
                                  + "System.currentTimeMillis());"));
        assertTrue(went.indexOf("finallongsent_timestamp=row.sent_timestamp+index;") > 0);
        assertTrue(body(group, "staticbooleansend_ngch_syncmsg(").contains(
                "longtimestamp_tmp=(MessageClock.recordMs(m)/1000);"));
        // The field and a text with no file, each part as it went (GroupWholeSend.sendText), dated as its row.
        assertTrue(bare(read(JAVA + "GroupMessageListActivity.java")).contains(
                "GroupWholeSend.sendText(send_group_id,group_num,wire,messages,t,"));
        // KHANDAQ (GRP-16): of the parts as they go, the block of its topic opening them.
        final String whole = body(bare(read(JAVA + "GroupWholeSend.java")),
                                  "staticStopsendText(finalStringgroupId,finallonggroupNumber,finalStringtext,"
                                  + "finalList<MessageSplitter.GroupCut>messages,finallongt,finalRowsrows,"
                                  + "@NullablefinalStringtopic)");
        assertTrue(whole.indexOf("finallongsent=at+k;")
                   < whole.indexOf("GroupWrittenTime.afterText(groupId,messageId,sent,System.currentTimeMillis());"));
        assertTrue(whole.indexOf("finallongsent=at+k;") > 0);
        final String preview = bare(read(JAVA + "MediaSendPreviewHelper.java"));
        assertTrue(preview.contains(
                "GroupWrittenTime.afterText(groupId,message_id,first_sent_timestamp+i,System.currentTimeMillis());"));
        assertTrue(preview.contains("GroupWholeSend.sendText(groupId,group_num,text,messages,"));
        assertTrue(bare(read(JAVA + "HelperGeneric.java")).contains(
                "returnMessageClock.shownMs(outgoing,MessageClock.saysItsTime(m),MessageClock.saidMs(m),"
                + "m.rcvd_timestamp);"));
        assertTrue(bare(read(JAVA + "GroupMessagelistAdapter.java")).contains(
                "a.written_timestamp!=b.written_timestamp"));
    }

    @Test
    public void the_database_keeps_it()
    {
        final String main = read(JAVA + "MainActivity.java");
        final java.util.regex.Matcher version = java.util.regex.Pattern.compile(
                "ORMA_CURRENT_DB_SCHEMA_VERSION\\s*=\\s*(\\d+)\\s*;").matcher(main);
        assertTrue(version.find());
        assertTrue(Integer.parseInt(version.group(1)) >= 10253);
        final String step = bare(body(body(main, "upgrade_db_schema_do("), "if (new_version == 10253)"));
        assertTrue(step, step.contains(
                "run_multi_sql(\"ALTERTABLEGroupMessageADDCOLUMNwritten_timestampINTEGERNOTNULLDEFAULT0\");"));
        final String sorm = read("src/main/java/com/zoffcc/applications/sorm/GroupMessage.java");
        final String insert = bare(body(sorm, "public long insert()"));
        final java.util.regex.Matcher bind = java.util.regex.Pattern.compile(
                "insert_pstmt\\.setLong\\((\\d+),this\\.written_timestamp\\);").matcher(insert);
        assertTrue(bind.find());
        assertTrue(insert.contains("+\",written_timestamp\"") && insert.contains("+\",?" + bind.group(1) + "\""));
        assertTrue(bare(sorm).contains("out.written_timestamp=rs.getLong(\"written_timestamp\");"));
        assertTrue(bare(sorm).contains("out.written_timestamp=in.written_timestamp;"));
        assertTrue(bare(sorm).contains("this.sql_set=this.sql_set+\"written_timestamp=?\"+(BINDVAR_OFFSET_SET+"
                                       + "bind_set_count)+\"\";bind_set_vars.add(newOrmaBindvar(BINDVAR_TYPE_Long,"
                                       + "written_timestamp));"));
    }
}
