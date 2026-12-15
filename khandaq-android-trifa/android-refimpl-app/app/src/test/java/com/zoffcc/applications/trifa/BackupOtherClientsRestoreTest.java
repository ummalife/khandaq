package com.zoffcc.applications.trifa;

import android.app.Application;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (PRF-02, docs/PROFILE-BACKUP.md 10.4 step 4): every chat and line of the backups the other clients' writers
 * made (tools/profile-backup/made_by_clients.json), as the reference reads them, written into Android's database by its
 * restore (AndroidBackupImport) in memory: a row for every line in its order and time, the same words, a text not sent
 * as one whose sending failed (Send again by hand, never sent by itself), each chat with a person and a group in its
 * table. A call's line is passed over here: its row is written in the words of the app's strings, which a unit test
 * does not have. The files are sealed in the media store at the start, on a device only.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class BackupOtherClientsRestoreTest
{
    private static final String MADE_BY_CLIENTS = "../../../tools/profile-backup/made_by_clients.json";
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

    @Test
    public void everyLineAnotherClientWroteBecomesARowHere() throws IOException
    {
        final File file = new File(MADE_BY_CLIENTS);
        assertTrue("read from the repository: " + file.getAbsolutePath(), file.isFile());
        final String text = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        final JsonObject made = JsonParser.parseString(text).getAsJsonObject();
        final Gson gson = new Gson();
        int others = 0;
        int unsent = 0;
        for (final JsonElement element : made.getAsJsonArray("backups"))
        {
            final JsonObject backup = element.getAsJsonObject();
            if ("android".equals(backup.get("client").getAsString()))
            {
                continue;
            }
            others++;
            final String which = backup.get("case").getAsString();
            for (final JsonElement chatElement : backup.getAsJsonObject("reads").getAsJsonArray("chats"))
            {
                db = new InMemoryOrma();
                TrifaToxService.orma = db;
                final AndroidBackupImport restore = new AndroidBackupImport(RuntimeEnvironment.getApplication());
                final JsonObject chat = chatElement.getAsJsonObject();
                @SuppressWarnings("unchecked")
                final Map<String, Object> header = numbersWhole(gson.fromJson(chat.get("header"), Map.class));
                restore.chat(header);
                final List<Map<String, Object>> lines = new ArrayList<>();
                for (final JsonElement lineElement : chat.getAsJsonArray("messages"))
                {
                    @SuppressWarnings("unchecked")
                    final Map<String, Object> line = numbersWhole(gson.fromJson(lineElement, Map.class));
                    if (line.containsKey("call"))
                    {
                        continue;
                    }
                    restore.message(line);
                    lines.add(line);
                }
                final String kind = (String) header.get("chat");
                if ("group".equals(kind))
                {
                    final List<GroupMessage> rows = db.selectFromGroupMessage().orderBySent_timestampAsc().toList();
                    assertEquals(which + ": rows of the group", lines.size(), rows.size());
                    final List<GroupDB> groups = db.selectFromGroupDB().toList();
                    assertEquals(1, groups.size());
                    assertEquals(((String) header.get("key")).toLowerCase(Locale.ROOT), groups.get(0).group_identifier);
                    // KHANDAQ (PRF-02): a group we are in comes back active, or the first start leaves it
                    // (HelperGroup.prune_stale_tox_groups).
                    assertEquals(which, !Boolean.TRUE.equals(header.get("left")), groups.get(0).group_active);
                    for (int i = 0; i < lines.size(); i++)
                    {
                        final Map<String, Object> line = lines.get(i);
                        final GroupMessage row = rows.get(i);
                        assertEquals(which, BackupContent.whole(line.get("t")), row.sent_timestamp);
                        assertEquals(which, "me".equals(line.get("from")) ? 1 : 0, row.direction);
                        if (line.containsKey("text"))
                        {
                            assertEquals(which, line.get("text"), row.text);
                        }
                    }
                    continue;
                }
                final String chatId = "saved".equals(kind) ? FavoritesChatHelper.CHAT_ID : (String) header.get("key");
                final List<Message> rows = new ArrayList<>();
                for (final Message m : db.selectFromMessage().orderBySent_timestampAsc().toList())
                {
                    if (chatId.equals(m.tox_friendpubkey))
                    {
                        rows.add(m);
                    }
                }
                assertEquals(which + ": rows of " + kind, lines.size(), rows.size());
                if ("person".equals(kind))
                {
                    assertEquals(1, db.selectFromFriendList().tox_public_key_stringEq(chatId).toList().size());
                }
                for (int i = 0; i < lines.size(); i++)
                {
                    final Map<String, Object> line = lines.get(i);
                    final Message row = rows.get(i);
                    assertEquals(which, BackupContent.whole(line.get("t")), row.sent_timestamp);
                    assertEquals(which, "me".equals(line.get("from")) ? 1 : 0, row.direction);
                    if (line.containsKey("text"))
                    {
                        assertEquals(which, line.get("text"), row.text);
                    }
                    if (!"me".equals(line.get("from")) && !line.containsKey("file"))
                    {
                        // KHANDAQ (PRF-02): a text of theirs as one that comes is kept: read is the receipt of ours,
                        // and the list draws a read text of theirs with a holder it never fills ("...").
                        assertFalse(which, row.read);
                    }
                    if ("unsent".equals(line.get("state")))
                    {
                        // Failed, outside every loop that sends by itself (MessageDeliveryRetryHelper.isDirectFailed).
                        assertEquals(which, 0, row.message_id);
                        assertEquals(which, MessageDeliveryWatchdog.MAX_SEND_RETRIES, row.send_retries);
                        unsent++;
                    }
                    else
                    {
                        assertTrue(which, row.message_id != 0);
                    }
                }
            }
        }
        assertEquals(3, others);
        assertEquals(2, unsent);
    }

    /**
     * KHANDAQ (GRP-24, docs/PROFILE-BACKUP.md 4.7): a file of a member with sentAt, as the desktop and iOS write it, is
     * written dated by when it said it was sent, standing at t, when it came; one without, from a backup made before or
     * by Android, by t.
     */
    @Test
    public void a_file_of_a_member_keeps_the_time_it_said_and_stands_where_it_came() throws IOException
    {
        final String group = "AB".repeat(32);
        final String member = "CD".repeat(32);
        final long came = 1_797_332_400_000L;
        final long sent = came - 71L * 60L * 1000L;
        final AndroidBackupImport restore = new AndroidBackupImport(RuntimeEnvironment.getApplication());
        final Map<String, Object> header = new java.util.LinkedHashMap<>();
        header.put("chat", "group");
        header.put("key", group);
        restore.chat(header);
        for (final Object[] one : new Object[][]{{"voice.opus", came, sent, "31"}, {"old.pdf", came + 1000L, null, "32"}})
        {
            final Map<String, Object> file = new java.util.LinkedHashMap<>();
            file.put("name", one[0]);
            file.put("size", 6L);
            file.put("id", ((String) one[3]).repeat(32));
            final Map<String, Object> line = new java.util.LinkedHashMap<>();
            line.put("t", one[1]);
            line.put("from", member);
            line.put("name", "Hafsa");
            line.put("file", file);
            if (one[2] != null)
            {
                line.put("sentAt", one[2]);
            }
            restore.message(line);
        }
        final List<GroupMessage> rows = db.selectFromGroupMessage().orderByIdAsc().toList();
        assertEquals(2, rows.size());
        assertEquals(came, rows.get(0).rcvd_timestamp);
        assertEquals(sent, rows.get(0).sent_timestamp);
        assertEquals(sent, MessageClock.shownMs(rows.get(0)));
        assertEquals(came, GroupMessageLayoutHelper.effectiveSortTimestampMs(rows.get(0)));
        assertEquals(came + 1000L, rows.get(1).sent_timestamp);
        assertEquals(came + 1000L, MessageClock.shownMs(rows.get(1)));
    }

    /**
     * KHANDAQ (PRF-02, 14.12.2026): a profile a restore of 0.2.109 or 0.2.110 wrote has its texts of theirs as read;
     * the start writes them once as the app keeps a text that comes, the incoming texts alone (BackupRestoreDeviceTest
     * runs the statement on a device's own database).
     */
    @Test
    public void the_texts_a_restore_kept_as_read_are_repaired_once_at_the_start() throws IOException
    {
        assertEquals("update Message set read=false where direction=0 and read=true and TRIFA_MESSAGE_TYPE=0",
                     AndroidBackupImport.READ_REPAIR_SQL);
        final String service = new String(Files.readAllBytes(new File(
                "src/main/java/com/zoffcc/applications/trifa/TrifaToxService.java").toPath()), StandardCharsets.UTF_8);
        assertTrue(service.contains("if (AndroidBackupImport.repairRestoredTextsOnce())"));
    }

    /** Gson reads every JSON number as a double; the reader of a backup gives the whole ones as long. */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> numbersWhole(final Map<String, Object> map)
    {
        for (final Map.Entry<String, Object> entry : map.entrySet())
        {
            final Object value = entry.getValue();
            if (value instanceof Double && ((Double) value) == Math.rint((Double) value))
            {
                entry.setValue(((Double) value).longValue());
            }
            else if (value instanceof Map)
            {
                numbersWhole((Map<String, Object>) value);
            }
        }
        return map;
    }
}
