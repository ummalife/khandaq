package com.zoffcc.applications.trifa;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.TRIFADatabaseGlobalsNew;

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
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-16, docs/PROFILE-BACKUP.md 4.7): the drafts of the topics of a group go through a backup on Android, in
 * the key {@code topicDrafts} of the group's chat line, each by its topic's id in upper case; General's stays
 * {@code draft}. The reader keeps the key as the reference does (the {@code topicDrafts} vectors): whole when it reads,
 * left out whole when it does not, never a refusal. The writer puts at most 100 topics and 64 KiB of words in all,
 * smallest id first, each draft whole and without the reply begun with it, and keeps the chat's line within 256 KiB;
 * the restore writes each back as the draft of its topic.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class BackupTopicDraftsTest
{
    private static final String GROUP = "882321a41fa5250e0d46c3157372b41efb6b460c8d311e481cc357f8552f1dc2";
    private static final String OTHER_GROUP = "b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b20002";
    private static final String TOPIC_A = "0a1b2c3d4e5f6071";
    private static final String TOPIC_B = "7f00000000000001";
    private static final String TOPIC_C = "7f00000000000002";
    private static final String TOPIC_D = "7f00000000000003";
    private static final String GENERAL_WORDS = "Bring the charger";
    private static final String A_WORDS = "Tickets for the train";
    private static final String B_WORDS = "Photos from the trip";
    /** docs/PROFILE-BACKUP.md 4.7: at most 100 topics, their words at most 64 KiB together. */
    private static final int TOPICS_MAX = 100;
    private static final int WORDS_MAX = 64 * 1024;

    private InMemoryOrma db;

    @Before
    public void setUp()
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
    }

    @After
    public void tearDown() throws InterruptedException
    {
        settle();
        TrifaToxService.orma = null;
    }

    // ---- the reader ----

    /** Each line of the vectors with topicDrafts reads as the reference reads it, none refused. */
    @Test
    public void every_line_with_drafts_of_topics_reads_as_the_reference_reads_it() throws Exception
    {
        final Gson gson = new Gson();
        int cases = 0;
        int kept = 0;
        for (final JsonElement element : ProfileRestoreTest.vectors().getAsJsonObject("topicDrafts")
                                                           .getAsJsonArray("lines"))
        {
            final JsonObject c = element.getAsJsonObject();
            final String name = c.get("case").getAsString();
            final byte[] line = c.get("line").getAsString().getBytes(StandardCharsets.UTF_8);
            final JsonObject reads = c.getAsJsonObject("reads");
            assertEquals(name, reads, gson.toJsonTree(BackupContent.checkChatHeader(line)));
            kept += reads.has("topicDrafts") ? 1 : 0;
            cases++;
        }
        assertEquals(18, cases);
        assertEquals("kept where it reads", 5, kept);
    }

    // ---- the writer ----

    /**
     * General's draft goes as draft, each topic's by its id in upper case, smallest id first, its words alone: not the
     * reply begun with them, nothing of another group.
     */
    @Test
    public void a_group_writes_the_drafts_of_its_topics_by_their_ids_and_generals_as_draft() throws IOException
    {
        group(GROUP);
        group(OTHER_GROUP);
        store("draft_g_" + GROUP, GENERAL_WORDS);
        store(topicKey(GROUP, TOPIC_B), B_WORDS);
        store(topicKey(GROUP, TOPIC_A), A_WORDS);
        store("draft_reply_g_" + GROUP + "#" + TOPIC_A, "{\"id\":7,\"tail\":\"\",\"text\":\"the quote\"}");
        store(topicKey(OTHER_GROUP, TOPIC_A), "Words of another group");

        final Map<String, Object> h = header(GROUP);
        assertEquals(GENERAL_WORDS, h.get("draft"));
        assertEquals("{\"0A1B2C3D4E5F6071\":\"" + A_WORDS + "\",\"7F00000000000001\":\"" + B_WORDS + "\"}",
                     new String(BackupContent.json(h.get("topicDrafts")), StandardCharsets.UTF_8));
        assertEquals("the reader keeps what the writer wrote", h.get("topicDrafts"),
                     BackupContent.checkChatHeader(BackupContent.json(h)).get("topicDrafts"));
    }

    /** A group whose topics have no words left writes no topicDrafts; a key of no topic is not a topic's draft. */
    @Test
    public void a_group_without_drafts_of_topics_writes_no_key() throws IOException
    {
        group(GROUP);
        store("draft_g_" + GROUP, GENERAL_WORDS);
        store(topicKey(GROUP, TOPIC_A), "");
        store(topicKey(GROUP, "0000000000000000"), "no topic");
        store(topicKey(GROUP, "7f0000000000000"), "an id of 15 digits");

        final Map<String, Object> h = header(GROUP);
        assertEquals(GENERAL_WORDS, h.get("draft"));
        assertFalse(String.valueOf(h), h.containsKey("topicDrafts"));
    }

    /** At most 100 topics: those of the smallest ids, the 101st left out. */
    @Test
    public void at_most_100_topics_go_those_of_the_smallest_ids() throws IOException
    {
        group(GROUP);
        for (int i = 1; i <= TOPICS_MAX + 1; i++)
        {
            store(topicKey(GROUP, String.format(Locale.ROOT, "%016x", i)), "x");
        }
        final Map<String, Object> drafts = topicDrafts(header(GROUP));
        assertNotNull(drafts);
        assertEquals(TOPICS_MAX, drafts.size());
        assertTrue(drafts.containsKey(String.format(Locale.ROOT, "%016X", TOPICS_MAX)));
        assertFalse(drafts.containsKey(String.format(Locale.ROOT, "%016X", TOPICS_MAX + 1)));
    }

    /**
     * A draft that would take the words past 64 KiB together is left out whole, the next ones still go; so is one
     * longer than 64 KiB alone. What goes, goes whole: 64 KiB together, exactly.
     */
    @Test
    public void a_draft_that_would_pass_64_kib_of_words_is_left_out_whole() throws IOException
    {
        group(GROUP);
        store(topicKey(GROUP, TOPIC_A), "a".repeat(40 * 1024));
        store(topicKey(GROUP, TOPIC_B), "b".repeat(30 * 1024));
        store(topicKey(GROUP, TOPIC_C), "c".repeat(24 * 1024));
        store(topicKey(GROUP, TOPIC_D), "d".repeat(WORDS_MAX + 1));

        final Map<String, Object> drafts = topicDrafts(header(GROUP));
        assertNotNull(drafts);
        assertEquals(Arrays.asList(upper(TOPIC_A), upper(TOPIC_C)), new ArrayList<>(drafts.keySet()));
        assertEquals("a".repeat(40 * 1024), drafts.get(upper(TOPIC_A)));
        assertEquals("c".repeat(24 * 1024), drafts.get(upper(TOPIC_C)));
    }

    /** The chat's line stays within 256 KiB: the drafts of the greatest ids go until it does. */
    @Test
    public void the_line_of_the_chat_stays_within_256_kib_without_the_last_drafts() throws IOException
    {
        group(GROUP);
        // A quote is written as two bytes: General's draft takes 128 KiB of the line, each topic's 64 KiB.
        store("draft_g_" + GROUP, "\"".repeat(WORDS_MAX));
        store(topicKey(GROUP, TOPIC_A), "\"".repeat(WORDS_MAX / 2));
        store(topicKey(GROUP, TOPIC_B), "\"".repeat(WORDS_MAX / 2));

        final Map<String, Object> h = header(GROUP);
        final int length = BackupContent.json(h).length;
        assertTrue(length + " bytes", length <= BackupContent.LINE_MAX);
        final Map<String, Object> drafts = topicDrafts(h);
        assertNotNull(drafts);
        assertEquals(Collections.singletonList(upper(TOPIC_A)), new ArrayList<>(drafts.keySet()));
        assertEquals("\"".repeat(WORDS_MAX), h.get("draft"));
    }

    /** A topic's draft typed a moment ago goes in though it is not written into the database yet. */
    @Test
    public void a_draft_of_a_topic_typed_a_moment_ago_goes_in_before_it_is_written() throws Exception
    {
        group(GROUP);
        final CountDownLatch holding = new CountDownLatch(1);
        final CountDownLatch gate = new CountDownLatch(1);
        ChatDraftHelper.WRITER.execute(() -> {
            holding.countDown();
            try
            {
                gate.await(20, TimeUnit.SECONDS);
            }
            catch (InterruptedException e)
            {
                Thread.currentThread().interrupt();
            }
        });
        assertTrue(holding.await(20, TimeUnit.SECONDS));
        try
        {
            ChatDraftHelper.save_group_draft(ForumTopicPlace.ofTopic(TOPIC_A).chatId(GROUP), A_WORDS);
            assertNull("not written yet", stored(topicKey(GROUP, TOPIC_A)));
            final Map<String, Object> drafts = topicDrafts(header(GROUP));
            assertNotNull(drafts);
            assertEquals(Collections.singletonMap(upper(TOPIC_A), A_WORDS), drafts);
        }
        finally
        {
            gate.countDown();
        }
    }

    // ---- the restore ----

    /** Each draft comes back as the draft of its topic, the one its screen opens; General's as before. */
    @Test
    public void the_restore_writes_each_draft_back_as_the_draft_of_its_topic() throws Exception
    {
        final AndroidBackupImport restore = new AndroidBackupImport(RuntimeEnvironment.getApplication());
        restore.chat(BackupContent.checkChatHeader(BackupContent.json(groupLine())));

        assertEquals(GENERAL_WORDS, stored("draft_g_" + GROUP));
        assertEquals(A_WORDS, stored(topicKey(GROUP, TOPIC_A)));
        assertEquals(B_WORDS, stored(topicKey(GROUP, TOPIC_B)));
        assertNull("no reply comes with them", stored("draft_reply_g_" + GROUP + "#" + TOPIC_A));
        assertEquals(A_WORDS, ChatDraftHelper.load_group_draft(ForumTopicPlace.ofTopic(TOPIC_A).chatId(GROUP)));
        assertEquals(GENERAL_WORDS, ChatDraftHelper.load_group_draft(ForumTopicPlace.GENERAL.chatId(GROUP)));
    }

    /** A key that does not read is left out whole: none of its drafts comes back, the chat and General's do. */
    @Test
    public void a_key_that_does_not_read_restores_none_of_it_and_the_chat_comes_back() throws Exception
    {
        final Map<String, Object> line = groupLine();
        drafts(line).put(upper(TOPIC_C), "");
        final AndroidBackupImport restore = new AndroidBackupImport(RuntimeEnvironment.getApplication());
        restore.chat(BackupContent.checkChatHeader(BackupContent.json(line)));

        assertEquals(1, db.selectFromGroupDB().count());
        assertEquals(GENERAL_WORDS, stored("draft_g_" + GROUP));
        assertNull(stored(topicKey(GROUP, TOPIC_A)));
        assertNull(stored(topicKey(GROUP, TOPIC_B)));
    }

    /** A draft under an id that names no topic never comes back over General's, whatever hands it over. */
    @Test
    public void a_draft_under_no_topic_id_is_never_written_over_generals() throws Exception
    {
        final Map<String, Object> header = new LinkedHashMap<>();
        header.put("chat", "group");
        header.put("key", upper(GROUP));
        header.put("draft", GENERAL_WORDS);
        final Map<String, Object> drafts = new LinkedHashMap<>();
        drafts.put("0000000000000000", "no topic");
        drafts.put("general", "no topic either");
        header.put("topicDrafts", drafts);
        new AndroidBackupImport(RuntimeEnvironment.getApplication()).chat(header);

        assertEquals(GENERAL_WORDS, stored("draft_g_" + GROUP));
        assertEquals(1, db.selectFromTRIFADatabaseGlobalsNew().keyLike("draft\\_%").count());
    }

    /** A backup made by Android and restored by Android keeps the draft of each topic. */
    @Test
    public void a_backup_through_android_keeps_the_drafts_of_the_topics() throws Exception
    {
        group(GROUP);
        store("draft_g_" + GROUP, GENERAL_WORDS);
        store(topicKey(GROUP, TOPIC_A), A_WORDS);
        store(topicKey(GROUP, TOPIC_B), "Two points:\nملاحظة");
        final byte[] line = BackupContent.json(header(GROUP));

        settle();
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        new AndroidBackupImport(RuntimeEnvironment.getApplication()).chat(BackupContent.checkChatHeader(line));

        assertEquals(GENERAL_WORDS, stored("draft_g_" + GROUP));
        assertEquals(A_WORDS, stored(topicKey(GROUP, TOPIC_A)));
        assertEquals("Two points:\nملاحظة", stored(topicKey(GROUP, TOPIC_B)));
    }

    // ---- helpers ----

    private void group(final String id)
    {
        final GroupDB group = new GroupDB();
        group.group_identifier = id;
        group.name = "Trip planning";
        db.insertIntoGroupDB(group);
    }

    private void store(final String key, final String value)
    {
        final TRIFADatabaseGlobalsNew row = new TRIFADatabaseGlobalsNew();
        row.key = key;
        row.value = value;
        db.insertIntoTRIFADatabaseGlobalsNew(row);
    }

    private String stored(final String key)
    {
        final List<TRIFADatabaseGlobalsNew> rows = db.selectFromTRIFADatabaseGlobalsNew().keyEq(key).toList();
        return rows.isEmpty() ? null : rows.get(0).value;
    }

    /** The key a topic's draft is kept by in g_opts (ChatDraftHelper, ForumTopicPlace.chatId). */
    private static String topicKey(final String group, final String topic)
    {
        return "draft_g_" + group + "#" + topic;
    }

    private static String upper(final String id)
    {
        return id.toUpperCase(Locale.ROOT);
    }

    /** The chat line AndroidBackupSource writes for the group {@code id}. */
    private static Map<String, Object> header(final String id) throws IOException
    {
        for (final BackupExport.Chat chat : new AndroidBackupSource(RuntimeEnvironment.getApplication()).chats())
        {
            final Map<String, Object> h = chat.header();
            if ("group".equals(h.get("chat")) && upper(id).equals(h.get("key")))
            {
                return h;
            }
        }
        throw new AssertionError("no chat line of the group");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> topicDrafts(final Map<String, Object> header)
    {
        return (Map<String, Object>) header.get("topicDrafts");
    }

    /** A group's chat line as a backup carries it: General's draft and those of topics A and B. */
    private static Map<String, Object> groupLine()
    {
        final Map<String, Object> line = new LinkedHashMap<>();
        line.put("chat", "group");
        line.put("key", upper(GROUP));
        line.put("name", "Trip planning");
        line.put("draft", GENERAL_WORDS);
        final Map<String, Object> drafts = new LinkedHashMap<>();
        drafts.put(upper(TOPIC_A), A_WORDS);
        drafts.put(upper(TOPIC_B), B_WORDS);
        line.put("topicDrafts", drafts);
        return line;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> drafts(final Map<String, Object> line)
    {
        return (Map<String, Object>) line.get("topicDrafts");
    }

    /** What ChatDraftHelper.WRITER was given is done. */
    private static void settle() throws InterruptedException
    {
        final CountDownLatch done = new CountDownLatch(1);
        ChatDraftHelper.WRITER.execute(done::countDown);
        assertTrue(done.await(20, TimeUnit.SECONDS));
    }
}
