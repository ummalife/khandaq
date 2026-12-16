package com.zoffcc.applications.trifa;

import com.google.gson.Gson;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

/**
 * KHANDAQ (MSG-35, docs/PROFILE-BACKUP.md 4.7): the moment a member's text of a group was written, which its author's
 * 02 69 said (docs/MESSAGE-TIME-AND-EDITS.md section 2.5), goes through a backup. Android's reader keeps {@code written}
 * as the reference does (the {@code textWritten} vectors); its writer puts it on the line of a member's text its row is
 * dated by, and on no other; its restore dates the text by it, standing where it came.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class BackupGroupTextWrittenTest
{
    private static final String GROUP = "882321a41fa5250e0d46c3157372b41efb6b460c8d311e481cc357f8552f1dc2";
    private static final String MEMBER = "B2F10AF75048AECFB6072DCB2C6A2F44A60F7B883EC06417DD317834040C17A3";
    private static final long CAME = 1_797_332_400_000L;
    private static final long WRITTEN = CAME - 25L * 60L * 1000L;
    private InMemoryOrma db;

    @Before
    public void setUp()
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
    }

    @After
    public void tearDown()
    {
        TrifaToxService.orma = null;
    }

    /** Each line of the vectors with written reads as the reference reads it: kept from 1 to t on a member's text. */
    @Test
    public void every_line_with_the_time_a_text_was_written_reads_as_the_reference_reads_it() throws IOException
    {
        final Gson gson = new Gson();
        int cases = 0;
        int kept = 0;
        for (final JsonElement element : ProfileRestoreTest.vectors().getAsJsonObject("textWritten")
                                                           .getAsJsonArray("lines"))
        {
            final JsonObject c = element.getAsJsonObject();
            final String name = c.get("case").getAsString();
            final byte[] line = c.get("line").getAsString().getBytes(StandardCharsets.UTF_8);
            final JsonObject reads = c.getAsJsonObject("reads");
            assertEquals(name, reads,
                         gson.toJsonTree(BackupContent.checkMessage(line, c.get("chat").getAsString())));
            kept += reads.has("written") ? 1 : 0;
            cases++;
        }
        assertEquals(11, cases);
        assertEquals("kept where it reads", 3, kept);
    }

    /**
     * The writer: a member's text its author's 02 69 dated carries written, before t, where it stands; a member's text
     * that said no time, one dated at the moment it came, ours and a member's file carry none.
     */
    @Test
    public void a_member_text_dated_by_its_author_is_written_with_when_it_was_written() throws IOException
    {
        final GroupDB group = new GroupDB();
        group.group_identifier = GROUP;
        group.name = "Hiking club";
        db.insertIntoGroupDB(group);
        db.insertIntoGroupMessage(text("Written at the camp", 0, CAME, WRITTEN));
        db.insertIntoGroupMessage(text("Live", 0, CAME + 1000L, 0L));
        db.insertIntoGroupMessage(text("Dated when it came", 0, CAME + 2000L, CAME + 2000L));
        db.insertIntoGroupMessage(text("Ours", 1, CAME + 3000L, WRITTEN));
        final GroupMessage file = text("voice.opus", 0, CAME + 4000L, WRITTEN);
        file.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        file.file_name = "voice.opus";
        file.filesize = 6L;
        file.msg_id_hash = "31".repeat(32);
        db.insertIntoGroupMessage(file);

        final List<Map<String, Object>> lines = groupLines();
        assertEquals(5, lines.size());
        assertEquals(CAME, ((Number) lines.get(0).get("t")).longValue());
        assertEquals(WRITTEN, ((Number) lines.get(0).get("written")).longValue());
        for (int i = 1; i < lines.size(); i++)
        {
            assertFalse(String.valueOf(lines.get(i)), lines.get(i).containsKey("written"));
        }
    }

    /**
     * The restore: a member's text with written is dated by it and stands at t, when it came; one without by t. A line
     * the writer made reads back the same, so a backup through Android keeps the time.
     */
    @Test
    public void a_restored_member_text_is_dated_by_when_it_was_written_and_stands_where_it_came() throws IOException
    {
        final AndroidBackupImport restore = new AndroidBackupImport(RuntimeEnvironment.getApplication());
        final Map<String, Object> header = new LinkedHashMap<>();
        header.put("chat", "group");
        header.put("key", GROUP.toUpperCase(Locale.ROOT));
        restore.chat(header);
        final Map<String, Object> dated = line("Written at the camp", CAME);
        dated.put("written", WRITTEN);
        restore.message(dated);
        restore.message(line("Live", CAME + 1000L));

        final List<GroupMessage> rows = db.selectFromGroupMessage().orderByIdAsc().toList();
        assertEquals(2, rows.size());
        assertEquals(WRITTEN, rows.get(0).written_timestamp);
        assertEquals(WRITTEN, MessageClock.shownMs(rows.get(0)));
        assertEquals(CAME, GroupMessageLayoutHelper.effectiveSortTimestampMs(rows.get(0)));
        assertEquals(0L, rows.get(1).written_timestamp);
        assertEquals(CAME + 1000L, MessageClock.shownMs(rows.get(1)));

        // The restore made the group's row; its lines written again.
        final List<Map<String, Object>> again = groupLines();
        assertEquals(2, again.size());
        assertEquals(WRITTEN, ((Number) again.get(0).get("written")).longValue());
        assertFalse(again.get(1).containsKey("written"));
    }

    private static GroupMessage text(final String words, final int direction, final long t, final long written)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = GROUP;
        m.tox_group_peer_pubkey = direction == 1 ? "" : MEMBER;
        m.tox_group_peername = direction == 1 ? "" : "Bilal";
        m.direction = direction;
        m.TOX_MESSAGE_TYPE = ToxVars.TOX_MESSAGE_TYPE.TOX_MESSAGE_TYPE_NORMAL.value;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.text = words;
        m.message_id_tox = "0a0b0c0d";
        m.sent_timestamp = t;
        m.rcvd_timestamp = t;
        m.written_timestamp = written;
        return m;
    }

    private static Map<String, Object> line(final String words, final long t)
    {
        final Map<String, Object> line = new LinkedHashMap<>();
        line.put("t", t);
        line.put("from", MEMBER);
        line.put("name", "Bilal");
        line.put("text", words);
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
