package com.zoffcc.applications.trifa;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Not sent; docs/PROFILE-BACKUP.md 4.7): the way the caption of a
 * file of ours in a group took goes through a backup. Android's reader keeps captionWay and captionOf as the reference
 * does (the captionWay vectors). With the switch on (GroupCaptionFields.sendOn) its writer puts captionWay on the line
 * of a file of ours whose caption took a way, and captionOf, the id of the file's line, on the line of each row of
 * such a caption; its restore applies the way, "" or the hash, gives a file of ours with no way that such a row names
 * the way "", and gives the rows of such a caption their marks again, as the reference does (captionWay, restore): a
 * caption that went in the fields stands as sent, and one that did not go with its file as not sent, neither with
 * Retry or Send again. With the switch off the lines and the rows are those of today.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class BackupCaptionWayTest
{
    private static final String GROUP = "3e7a91c05d2b48f6a1c9e0d7b5f3a2c18e6d4b0f9a7c5e3d1b2a4c6e8f0a1b3c";
    private static final String MEMBER = "C41D9A07E2B65F38D1A0C9E7B4F2A6D83E5C1B09F7A4D2E6C8B0A3F5D7E9C1B2";
    private static final long CAME = 1_797_332_400_000L;
    /** The SHA-256 of the bytes a caption went in, as the row of its file keeps it: hexadecimal in lower case. */
    private static final String WENT_IN = "5b".repeat(32);
    private static final String FIELDS_FILE = "41".repeat(32);
    private static final String NOT_GONE_FILE = "42".repeat(32);
    private static final String BEFORE_FILE = "43".repeat(32);
    private static final String MEMBER_FILE = "44".repeat(32);
    private static final String WAITED_FILE = "45".repeat(32);
    private InMemoryOrma db;
    private boolean sendWas;

    @Before
    public void setUp()
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        sendWas = GroupCaptionFields.sendOn;
    }

    @After
    public void tearDown()
    {
        GroupCaptionFields.sendOn = sendWas;
        TrifaToxService.orma = null;
    }

    /**
     * Each line of the vectors with captionWay or captionOf reads as the reference reads it: captionWay on a file of
     * ours, a hash in upper case or "", and captionOf on a text of ours with no gid that is not unsent; any other is
     * left out, never refused.
     */
    @Test
    public void every_line_with_the_way_of_a_caption_reads_as_the_reference_reads_it() throws IOException
    {
        final Gson gson = new Gson();
        int cases = 0;
        int kept = 0;
        for (final JsonElement element : ProfileRestoreTest.vectors().getAsJsonObject("captionWay")
                                                           .getAsJsonArray("lines"))
        {
            final JsonObject c = element.getAsJsonObject();
            final String name = c.get("case").getAsString();
            final byte[] line = c.get("line").getAsString().getBytes(StandardCharsets.UTF_8);
            final JsonObject reads = c.getAsJsonObject("reads");
            assertEquals(name, reads,
                         gson.toJsonTree(BackupContent.checkMessage(line, c.get("chat").getAsString())));
            kept += (reads.has("captionWay") || reads.has("captionOf")) ? 1 : 0;
            cases++;
        }
        assertEquals(16, cases);
        assertEquals("kept where it reads", 4, kept);
    }

    /**
     * The writer, the switch on: the line of a file of ours whose caption went in the fields of its BEGIN carries the
     * hash of those bytes, in upper case, and the line of the file whose caption did not go with it "", each row of
     * their captions the id of its file's line; a file of ours from before the way, a caption of ours that went as a
     * text, and a member's file and its caption carry neither.
     */
    @Test
    public void a_file_of_ours_is_written_with_the_way_its_caption_took_and_each_row_with_its_file() throws IOException
    {
        GroupCaptionFields.sendOn = true;
        rows();
        final List<Map<String, Object>> lines = groupLines();
        assertEquals(8, lines.size());
        assertEquals("the way its caption took", WENT_IN.toUpperCase(Locale.ROOT), lines.get(0).get("captionWay"));
        assertEquals("its row names it", FIELDS_FILE.toUpperCase(Locale.ROOT), lines.get(1).get("captionOf"));
        assertEquals("by the id of its line", ((Map<?, ?>) lines.get(0).get("file")).get("id"),
                     lines.get(1).get("captionOf"));
        assertFalse(lines.get(1).containsKey("gid"));
        assertEquals("sent", lines.get(1).get("state"));
        assertEquals("did not go with it", "", lines.get(2).get("captionWay"));
        assertEquals(NOT_GONE_FILE.toUpperCase(Locale.ROOT), lines.get(3).get("captionOf"));
        for (final int plain : new int[]{4, 5, 6, 7})
        {
            assertFalse(String.valueOf(lines.get(plain)), lines.get(plain).containsKey("captionWay"));
            assertFalse(String.valueOf(lines.get(plain)), lines.get(plain).containsKey("captionOf"));
        }
        for (final Map<String, Object> line : lines)
        {
            final Map<String, Object> read = BackupContent.checkMessage(BackupContent.json(line), "group");
            assertEquals("each line reads whole", line, read);
        }
    }

    /**
     * The restore, the switch on: a file of ours keeps the way its caption took, "" or the hash of the bytes it went
     * in, in lower case as the row of a file keeps a way; a file of ours with no way that a row of a caption names,
     * one that waited for its first BEGIN, takes the way "". A text of ours with captionOf names the row of its file,
     * its file's line before or after it, with no message id of its own: a caption that went in the fields stands as
     * sent, one that did not go with its file as not sent, and the helper canRetryGroup says no to each row. A row that
     * names no file of the backup stays as it was written: on its clock, as before. Written again, the lines say what
     * the rows keep.
     */
    @Test
    public void a_restore_applies_the_way_of_each_caption_and_gives_its_rows_their_marks() throws IOException
    {
        GroupCaptionFields.sendOn = true;
        final AndroidBackupImport restore = new AndroidBackupImport(RuntimeEnvironment.getApplication());
        restore.chat(header());
        restore.message(withKey(ourFileLine("IMG_4101.jpg", CAME, FIELDS_FILE), "captionWay",
                                WENT_IN.toUpperCase(Locale.ROOT)));
        restore.message(withKey(ourTextLine("At the river", CAME + 1L), "captionOf",
                                FIELDS_FILE.toUpperCase(Locale.ROOT)));
        restore.message(withKey(ourTextLine("Before its file", CAME + 10_000L), "captionOf",
                                NOT_GONE_FILE.toUpperCase(Locale.ROOT)));
        restore.message(withKey(ourFileLine("IMG_4102.jpg", CAME + 10_000L, NOT_GONE_FILE), "captionWay", ""));
        restore.message(withKey(ourTextLine("Of no file here", CAME + 20_000L), "captionOf",
                                BEFORE_FILE.toUpperCase(Locale.ROOT)));
        restore.message(ourFileLine("IMG_4105.jpg", CAME + 40_000L, WAITED_FILE));
        restore.message(withKey(ourTextLine("Waited for its file", CAME + 40_001L), "captionOf",
                                WAITED_FILE.toUpperCase(Locale.ROOT)));
        restore.chatEnd(0);

        final List<GroupMessage> rows = db.selectFromGroupMessage().orderByIdAsc().toList();
        assertEquals(7, rows.size());
        final GroupMessage inFields = rows.get(0);
        final GroupMessage notGone = rows.get(3);
        final GroupMessage waited = rows.get(5);
        assertEquals("the hash kept as the way", WENT_IN, inFields.begin_caption);
        assertEquals("the way of a caption that did not go", "", notGone.begin_caption);
        assertEquals("a file a row names, with no way: the way of one that did not go", "", waited.begin_caption);
        assertEquals("the row of a caption in the fields names its file", Long.toString(inFields.id),
                     rows.get(1).begin_caption);
        assertEquals("names its file, which came after it", Long.toString(notGone.id), rows.get(2).begin_caption);
        assertEquals("names the file that waited", Long.toString(waited.id), rows.get(6).begin_caption);
        for (final GroupMessage row : Arrays.asList(rows.get(1), rows.get(2), rows.get(4), rows.get(6)))
        {
            assertEquals("no message id of its own", "", row.message_id_tox);
        }
        assertEquals("sent", MessageStatusHelper.OutgoingStatus.SENT,
                     MessageStatusHelper.resolveGroupOutgoing(rows.get(1)));
        for (final GroupMessage row : Arrays.asList(rows.get(2), rows.get(6)))
        {
            assertEquals("not sent", MessageStatusHelper.OutgoingStatus.FAILED,
                         MessageStatusHelper.resolveGroupOutgoing(row));
        }
        for (final GroupMessage row : Arrays.asList(rows.get(1), rows.get(2), rows.get(6)))
        {
            assertFalse("the helper canRetryGroup says no", MessageDeliveryRetryHelper.canRetryGroup(row));
        }
        assertNull("a row of no file here as today", rows.get(4).begin_caption);
        assertEquals("on its clock as before", MessageStatusHelper.OutgoingStatus.SENDING,
                     MessageStatusHelper.resolveGroupOutgoing(rows.get(4)));

        final List<Map<String, Object>> again = groupLines();
        assertEquals(7, again.size());
        assertEquals("the way written again", WENT_IN.toUpperCase(Locale.ROOT), again.get(0).get("captionWay"));
        assertEquals(FIELDS_FILE.toUpperCase(Locale.ROOT), again.get(1).get("captionOf"));
        assertEquals(NOT_GONE_FILE.toUpperCase(Locale.ROOT), again.get(2).get("captionOf"));
        assertEquals("", again.get(3).get("captionWay"));
        assertFalse(again.get(4).containsKey("captionOf"));
        assertEquals("", again.get(5).get("captionWay"));
        assertEquals(WAITED_FILE.toUpperCase(Locale.ROOT), again.get(6).get("captionOf"));
    }

    /**
     * The restore, the switch on, of the chat of the vectors (captionWay, restore), each line read as a backup reads
     * it: the rows take what the reference applies, the way of each file of ours it lists, "" or the hash in lower
     * case as the row of a file keeps a way, and the mark of each row of a caption it lists; every other row keeps no
     * way and no mark.
     */
    @Test
    public void a_restore_of_the_chat_of_the_vectors_applies_what_the_reference_applies() throws IOException
    {
        GroupCaptionFields.sendOn = true;
        final JsonObject vector = ProfileRestoreTest.vectors().getAsJsonObject("captionWay")
                                                  .getAsJsonObject("restore");
        final AndroidBackupImport restore = new AndroidBackupImport(RuntimeEnvironment.getApplication());
        restore.chat(header());
        int lines = 0;
        for (final JsonElement line : vector.getAsJsonArray("lines"))
        {
            restore.message(BackupContent.checkMessage(line.getAsString().getBytes(StandardCharsets.UTF_8), "group"));
            lines++;
        }
        restore.chatEnd(0);
        final List<GroupMessage> rows = db.selectFromGroupMessage().orderByIdAsc().toList();
        assertEquals(lines, rows.size());
        final JsonObject applies = vector.getAsJsonObject("applies");
        final String[] expected = new String[rows.size()];
        for (final JsonElement way : applies.getAsJsonArray("ways"))
        {
            final JsonArray pair = way.getAsJsonArray();
            expected[pair.get(0).getAsInt()] = pair.get(1).getAsString().toLowerCase(Locale.ROOT);
        }
        for (final JsonElement mark : applies.getAsJsonArray("marks"))
        {
            final JsonArray pair = mark.getAsJsonArray();
            expected[pair.get(0).getAsInt()] = Long.toString(rows.get(pair.get(1).getAsInt()).id);
        }
        for (int i = 0; i < rows.size(); i++)
        {
            assertEquals("row " + i + ", " + rows.get(i).text, expected[i], rows.get(i).begin_caption);
        }
        assertEquals("four ways and four marks", 8,
                     applies.getAsJsonArray("ways").size() + applies.getAsJsonArray("marks").size());
    }

    /**
     * The switch off: the lines of the same rows are those of today, byte for byte, and a backup with the keys is
     * restored into the rows of today: the caption of ours on its clock, as today; the helper canRetryGroup, of the
     * old bind, says yes to it, and the bind of a group text offers no Retry.
     */
    @Test
    public void with_the_switch_off_the_lines_and_the_rows_are_those_of_today() throws IOException
    {
        GroupCaptionFields.sendOn = false;
        rows();
        final List<String> written = new ArrayList<>();
        for (final Map<String, Object> line : groupLines())
        {
            written.add(new String(BackupContent.json(line), StandardCharsets.UTF_8));
        }
        final String upper = MEMBER;
        assertEquals(Arrays.asList(
                "{\"t\":" + CAME + ",\"from\":\"me\",\"file\":{\"name\":\"IMG_4101.jpg\",\"size\":1000,\"id\":\""
                + FIELDS_FILE.toUpperCase(Locale.ROOT) + "\"},\"state\":\"sent\"}",
                "{\"t\":" + (CAME + 1L) + ",\"from\":\"me\",\"text\":\"At the river\",\"state\":\"sent\"}",
                "{\"t\":" + (CAME + 10_000L) + ",\"from\":\"me\",\"file\":{\"name\":\"IMG_4102.jpg\",\"size\":1000,"
                + "\"id\":\"" + NOT_GONE_FILE.toUpperCase(Locale.ROOT) + "\"},\"state\":\"sent\"}",
                "{\"t\":" + (CAME + 10_001L) + ",\"from\":\"me\",\"text\":\"Words that did not go\","
                + "\"state\":\"sent\"}",
                "{\"t\":" + (CAME + 20_000L) + ",\"from\":\"me\",\"file\":{\"name\":\"IMG_4103.jpg\",\"size\":1000,"
                + "\"id\":\"" + BEFORE_FILE.toUpperCase(Locale.ROOT) + "\"},\"state\":\"sent\"}",
                "{\"t\":" + (CAME + 20_001L) + ",\"from\":\"me\",\"text\":\"As a text\",\"state\":\"sent\","
                + "\"gid\":\"0A0B0C0D\"}",
                "{\"t\":" + (CAME + 30_000L) + ",\"from\":\"" + upper + "\",\"name\":\"A member\",\"file\":{\"name\":"
                + "\"IMG_4104.jpg\",\"size\":1000,\"id\":\"" + MEMBER_FILE.toUpperCase(Locale.ROOT) + "\"}}",
                "{\"t\":" + (CAME + 30_001L) + ",\"from\":\"" + upper + "\",\"name\":\"A member\",\"text\":"
                + "\"Their words\"}"), written);

        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        final AndroidBackupImport restore = new AndroidBackupImport(RuntimeEnvironment.getApplication());
        restore.chat(header());
        restore.message(withKey(ourFileLine("IMG_4102.jpg", CAME, NOT_GONE_FILE), "captionWay", ""));
        restore.message(withKey(ourTextLine("Words that did not go", CAME + 1L), "captionOf",
                                NOT_GONE_FILE.toUpperCase(Locale.ROOT)));
        restore.chatEnd(0);
        final List<GroupMessage> rows = db.selectFromGroupMessage().orderByIdAsc().toList();
        assertEquals(2, rows.size());
        assertNull("the file as today", rows.get(0).begin_caption);
        assertNull("its caption as today", rows.get(1).begin_caption);
        assertEquals("", rows.get(1).message_id_tox);
        assertEquals("on its clock", MessageStatusHelper.OutgoingStatus.SENDING,
                     MessageStatusHelper.resolveGroupOutgoing(rows.get(1)));
        assertTrue("the helper canRetryGroup, as today", MessageDeliveryRetryHelper.canRetryGroup(rows.get(1)));
    }

    // ---- the rows ----

    /**
     * The rows of the group: a file of ours whose caption went in the fields of its BEGIN and its row; one whose
     * caption did not go with it and its row; a file of ours from before the way and a caption of ours that went as a
     * text; a member's file with a caption in its fields and the row of that caption.
     */
    private void rows()
    {
        final GroupDB group = new GroupDB();
        group.group_identifier = GROUP;
        group.name = "Hiking club";
        db.insertIntoGroupDB(group);
        final GroupMessage inFields = file("IMG_4101.jpg", 1, CAME, FIELDS_FILE, WENT_IN);
        db.insertIntoGroupMessage(captionRow("At the river", inFields, CAME + 1L));
        final GroupMessage notGone = file("IMG_4102.jpg", 1, CAME + 10_000L, NOT_GONE_FILE, "");
        db.insertIntoGroupMessage(captionRow("Words that did not go", notGone, CAME + 10_001L));
        file("IMG_4103.jpg", 1, CAME + 20_000L, BEFORE_FILE, null);
        final GroupMessage asText = text("As a text", 1, CAME + 20_001L);
        asText.message_id_tox = "0a0b0c0d";
        db.insertIntoGroupMessage(asText);
        final GroupMessage theirs = file("IMG_4104.jpg", 0, CAME + 30_000L, MEMBER_FILE, WENT_IN);
        db.insertIntoGroupMessage(captionRow("Their words", theirs, CAME + 30_001L));
    }

    private GroupMessage file(final String name, final int direction, final long t, final String id,
                              final String way)
    {
        final GroupMessage m = text(name, direction, t);
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        m.file_name = name;
        m.filesize = 1000L;
        m.msg_id_hash = id;
        m.message_id_tox = "";
        m.begin_caption = way;
        m.id = db.insertIntoGroupMessage(m);
        return m;
    }

    /** A row of the caption of {@code file}, as the write of its first BEGIN marks it: its file's row, no id. */
    private static GroupMessage captionRow(final String words, final GroupMessage file, final long t)
    {
        final GroupMessage m = text(words, file.direction, t);
        m.message_id_tox = "";
        m.begin_caption = Long.toString(file.id);
        return m;
    }

    private static GroupMessage text(final String words, final int direction, final long t)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = GROUP;
        m.tox_group_peer_pubkey = direction == 1 ? "" : MEMBER;
        m.tox_group_peername = direction == 1 ? "" : "A member";
        m.direction = direction;
        m.TOX_MESSAGE_TYPE = ToxVars.TOX_MESSAGE_TYPE.TOX_MESSAGE_TYPE_NORMAL.value;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.text = words;
        m.sent_timestamp = t;
        m.rcvd_timestamp = t;
        return m;
    }

    // ---- the lines ----

    private static Map<String, Object> header()
    {
        final Map<String, Object> header = new LinkedHashMap<>();
        header.put("chat", "group");
        header.put("key", GROUP.toUpperCase(Locale.ROOT));
        return header;
    }

    private static Map<String, Object> ourFileLine(final String name, final long t, final String id)
    {
        final Map<String, Object> file = new LinkedHashMap<>();
        file.put("name", name);
        file.put("size", 48_213L);
        file.put("id", id.toUpperCase(Locale.ROOT));
        final Map<String, Object> line = new LinkedHashMap<>();
        line.put("t", t);
        line.put("from", "me");
        line.put("file", file);
        line.put("state", "sent");
        return line;
    }

    private static Map<String, Object> ourTextLine(final String words, final long t)
    {
        final Map<String, Object> line = new LinkedHashMap<>();
        line.put("t", t);
        line.put("from", "me");
        line.put("text", words);
        line.put("state", "sent");
        return line;
    }

    private static Map<String, Object> withKey(final Map<String, Object> line, final String key, final Object value)
    {
        line.put(key, value);
        return line;
    }

    private static List<Map<String, Object>> groupLines() throws IOException
    {
        final List<Map<String, Object>> out = new ArrayList<>();
        for (final BackupExport.Chat chat : new AndroidBackupSource(RuntimeEnvironment.getApplication()).chats())
        {
            if ("Group".equals(chat.getClass().getSimpleName()))
            {
                chat.lines(line -> out.add(line.line));
            }
        }
        return out;
    }
}
