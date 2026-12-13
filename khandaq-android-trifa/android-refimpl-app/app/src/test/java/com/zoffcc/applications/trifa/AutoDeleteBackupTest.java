package com.zoffcc.applications.trifa;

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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 31, docs/AUTO-DELETE.md section 8.3): auto-delete in the backup on Android. A backup never holds a
 * message that has ended when it is written, and one that has an end carries it ("expires"); the timer of a chat with
 * a person goes with its kept changes ("autoDelete"), our own timer of a group ("autoDeleteOwn") and the default of the
 * profile ("autoDeleteDefault"). A restore writes no message whose end has passed and counts it, and writes the ends
 * and timers back as they were. The reader keeps the keys, and leaves out a value it cannot read.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AutoDeleteBackupTest
{
    private static final String PERSON = "5F5A8619F6759771D68BF8DDB53C0A9799CD863A723AABA9C7B877E371EB4036";
    private static final String GROUP = "882321a41fa5250e0d46c3157372b41efb6b460c8d311e481cc357f8552f1dc2";
    private static final String MEMBER = "B2F10AF75048AECFB6072DCB2C6A2F44A60F7B883EC06417DD317834040C17A3";

    private InMemoryOrma db;
    private AutoDeleteGroupTest.Book book;
    private long now;

    /** What a restore wrote of auto-delete. */
    private static final class Writes implements AutoDeleteBook.Restore
    {
        final Map<String, String> timers = new HashMap<>();
        final Map<String, Long> ends = new HashMap<>();
        long defaultPeriod;

        @Override
        public void timer(final String chat, final String line)
        {
            timers.put(chat, line);
        }

        @Override
        public void end(final String chat, final long messageId, final long expiresMs)
        {
            ends.put(chat + "#" + messageId, expiresMs);
        }

        @Override
        public void defaultPeriod(final long seconds)
        {
            defaultPeriod = seconds;
        }
    }

    @Before
    public void setUp()
    {
        now = System.currentTimeMillis();
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        book = new AutoDeleteGroupTest.Book();
        AutoDeleteFriend.useStoreForTest(book);
    }

    @After
    public void tearDown()
    {
        TrifaToxService.orma = null;
        AutoDeleteFriend.useStoreForTest(new AutoDeleteBook.DatabaseStore());
    }

    private static Map<String, Object> text(final long t, final String from, final String words, final Long expires)
    {
        final Map<String, Object> line = new LinkedHashMap<>();
        line.put("t", t);
        line.put("from", from);
        line.put("text", words);
        if (expires != null)
        {
            line.put("expires", expires);
        }
        return line;
    }

    // ---- the restore ----

    @Test
    public void a_message_whose_end_passed_is_not_restored_and_one_still_going_keeps_its_end() throws IOException
    {
        final AndroidBackupImport restore = new AndroidBackupImport(RuntimeEnvironment.getApplication());
        final Writes writes = new Writes();
        restore.autoDeleteWrites = writes;
        final Map<String, Object> header = new LinkedHashMap<>();
        header.put("chat", "person");
        header.put("key", PERSON);
        restore.chat(header);
        restore.message(text(now - 7_200_000L, PERSON, "ended an hour ago", now - 3_600_000L));
        restore.message(text(now - 60_000L, "me", "going", now + 600_000L));
        restore.message(text(now - 30_000L, PERSON, "no timer", null));
        final List<Message> rows = db.selectFromMessage().orderBySent_timestampAsc().toList();
        assertEquals(2, rows.size());
        assertEquals("going", rows.get(0).text);
        assertEquals("no timer", rows.get(1).text);
        assertEquals(1, restore.autoDeleted());
        assertEquals(Long.valueOf(now + 600_000L), writes.ends.get(AutoDeleteBook.personChat(PERSON) + "#"
                                                                    + rows.get(0).id));
        assertEquals("the other has no end", 1, writes.ends.size());
    }

    @Test
    public void a_group_message_whose_end_passed_is_not_restored_either() throws IOException
    {
        final AndroidBackupImport restore = new AndroidBackupImport(RuntimeEnvironment.getApplication());
        final Writes writes = new Writes();
        restore.autoDeleteWrites = writes;
        final Map<String, Object> header = new LinkedHashMap<>();
        header.put("chat", "group");
        header.put("key", GROUP.toUpperCase());
        header.put("autoDeleteOwn", AutoDelete.WEEK);
        restore.chat(header);
        restore.message(text(now - 7_200_000L, MEMBER, "ended", now - 1L));
        restore.message(text(now - 60_000L, MEMBER, "going", now + 600_000L));
        final List<GroupMessage> rows = db.selectFromGroupMessage().toList();
        assertEquals(1, rows.size());
        assertEquals("going", rows.get(0).text);
        assertEquals(1, restore.autoDeleted());
        assertEquals(Long.valueOf(now + 600_000L), writes.ends.get(AutoDeleteBook.groupChat(GROUP) + "#"
                                                                    + rows.get(0).id));
        assertEquals(String.valueOf(AutoDelete.WEEK), writes.timers.get(AutoDeleteBook.groupChat(GROUP)));
    }

    @Test
    public void the_timer_of_a_person_and_the_default_come_back_as_they_were() throws IOException
    {
        final AutoDeleteBook.Held held = new AutoDeleteBook.Held(AutoDelete.Timer.NONE, null, new ArrayList<>())
                .taking(new AutoDelete.Timer(AutoDelete.DAY, 1, AutoDelete.Timer.THEM, 1_000L, true), Boolean.TRUE)
                .taking(new AutoDelete.Timer(AutoDelete.WEEK, 2, AutoDelete.Timer.ME, 2_000L, false), Boolean.FALSE);
        final List<Object> autoDelete = AutoDeleteBook.toBackup(held, PERSON);
        assertEquals(2, autoDelete.size());
        @SuppressWarnings("unchecked")
        final Map<String, Object> first = (Map<String, Object>) autoDelete.get(0);
        assertEquals(PERSON, first.get("by"));
        assertEquals(Boolean.TRUE, first.get("default"));
        @SuppressWarnings("unchecked")
        final Map<String, Object> last = (Map<String, Object>) autoDelete.get(1);
        assertEquals("me", last.get("by"));
        assertEquals(AutoDelete.WEEK, last.get("period"));

        final AndroidBackupImport restore = new AndroidBackupImport(RuntimeEnvironment.getApplication());
        final Writes writes = new Writes();
        restore.autoDeleteWrites = writes;
        final Map<String, Object> header = new LinkedHashMap<>();
        header.put("chat", "person");
        header.put("key", PERSON);
        header.put("autoDelete", autoDelete);
        restore.chat(header);
        restore.autoDeleteDefault(AutoDelete.MONTH);
        final AutoDeleteBook.Held back = AutoDeleteBook.decode(writes.timers.get(AutoDeleteBook.personChat(PERSON)));
        assertEquals(new AutoDelete.Timer(AutoDelete.WEEK, 2, AutoDelete.Timer.ME, 2_000L, false), back.timer);
        assertEquals(2, back.changes.size());
        assertNull("nothing said of it yet", back.confirmed);
        assertEquals(AutoDelete.MONTH, writes.defaultPeriod);
    }

    // ---- the reader ----

    @Test
    public void the_reader_keeps_the_keys_and_leaves_out_what_it_cannot_read() throws Exception
    {
        final Map<String, Object> line = text(5L, PERSON, "x", now + 1_000L);
        final Map<String, Object> read = BackupContent.checkMessage(BackupContent.json(line), "person");
        assertEquals(now + 1_000L, read.get("expires"));
        assertFalse("Saved Messages has no ends", BackupContent.checkMessage(
                BackupContent.json(text(5L, "me", "x", now + 1_000L)), "saved").containsKey("expires"));

        final Map<String, Object> group = new LinkedHashMap<>();
        group.put("chat", "group");
        group.put("key", GROUP.toUpperCase());
        group.put("autoDeleteOwn", AutoDelete.HOUR);
        assertEquals(AutoDelete.HOUR, BackupContent.checkChatHeader(BackupContent.json(group)).get("autoDeleteOwn"));
        group.put("autoDeleteOwn", 61L);
        assertFalse(BackupContent.checkChatHeader(BackupContent.json(group)).containsKey("autoDeleteOwn"));

        final Map<String, Object> person = new LinkedHashMap<>();
        person.put("chat", "person");
        person.put("key", PERSON);
        final Map<String, Object> change = new LinkedHashMap<>();
        change.put("period", AutoDelete.DAY);
        change.put("version", 1L);
        change.put("at", 1_000L);
        change.put("by", MEMBER);
        change.put("default", false);
        person.put("autoDelete", Arrays.asList(change));
        assertFalse("changed by somebody else", BackupContent.checkChatHeader(BackupContent.json(person))
                                                            .containsKey("autoDelete"));
        change.put("by", PERSON);
        assertNotNull(BackupContent.checkChatHeader(BackupContent.json(person)).get("autoDelete"));

        final Map<String, Object> profile = new LinkedHashMap<>();
        profile.put("autoDeleteDefault", AutoDelete.WEEK);
        assertEquals(AutoDelete.WEEK, BackupContent.checkAutoDeleteDefault(BackupContent.json(profile)));
        assertEquals(0L, BackupContent.checkAutoDeleteDefault("{}".getBytes(StandardCharsets.UTF_8)));
    }

    // ---- the backup ----

    @Test
    public void a_backup_holds_no_message_that_ended_and_carries_the_end_of_one_still_going() throws IOException
    {
        final com.zoffcc.applications.sorm.FriendList friend = new com.zoffcc.applications.sorm.FriendList();
        friend.tox_public_key_string = PERSON;
        db.insertIntoFriendList(friend);
        final long[] ids = new long[3];
        final String[] words = {"ended", "going", "plain"};
        for (int i = 0; i < 3; i++)
        {
            final Message m = new Message();
            m.tox_friendpubkey = PERSON;
            m.direction = 0;
            m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
            m.text = words[i];
            m.sent_timestamp = now - 10_000L + i;
            ids[i] = db.insertIntoMessage(m);
        }
        book.putEnd(AutoDeleteBook.personChat(PERSON), ids[0], now - 1L, true);
        book.putEnd(AutoDeleteBook.personChat(PERSON), ids[1], now + 60_000L, true);

        final GroupDB group = new GroupDB();
        group.group_identifier = GROUP;
        db.insertIntoGroupDB(group);
        final GroupMessage ended = new GroupMessage();
        ended.group_identifier = GROUP;
        ended.direction = 0;
        ended.tox_group_peer_pubkey = MEMBER;
        ended.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        ended.text = "ended in the group";
        ended.sent_timestamp = now - 5_000L;
        book.putEnd(AutoDeleteBook.groupChat(GROUP), db.insertIntoGroupMessage(ended), now - 1L, true);

        final List<Map<String, Object>> person = new ArrayList<>();
        final List<Map<String, Object>> groupLines = new ArrayList<>();
        for (final BackupExport.Chat chat : new AndroidBackupSource(RuntimeEnvironment.getApplication()).chats())
        {
            final String kind = chat.getClass().getSimpleName();
            if ("Person".equals(kind))
            {
                chat.lines(line -> person.add(line.line));
            }
            else if ("Group".equals(kind))
            {
                chat.lines(line -> groupLines.add(line.line));
            }
        }
        assertEquals(2, person.size());
        assertEquals("going", person.get(0).get("text"));
        assertEquals(now + 60_000L, person.get(0).get("expires"));
        assertEquals("plain", person.get(1).get("text"));
        assertFalse(person.get(1).containsKey("expires"));
        assertTrue("the group's ended message is not in it", groupLines.isEmpty());
    }
}
