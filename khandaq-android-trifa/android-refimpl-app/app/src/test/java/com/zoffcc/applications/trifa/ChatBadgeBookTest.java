package com.zoffcc.applications.trifa;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 19 B, 03.12.2026): the marks of the chat list in the app's database (docs/DESIGN-chatlist-badges.md
 * §6): the version step that adds their table, written and read back by the book's own store through the statements of
 * OrmaDatabase, on a real SQLite file here, so a restart finds what was there; the marks of messages that went by a way
 * that did not tell the book go at the start. Then the places of the app that tell the book, read from their source.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ChatBadgeBookTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String GROUP = "00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff";
    private static final String PERSON = "A1B2C3D4E5F60718293A4B5C6D7E8F90A1B2C3D4E5F60718293A4B5C6D7E8F90";
    private static final String MEMBER = "B1B2C3D4E5F60718293A4B5C6D7E8F90A1B2C3D4E5F60718293A4B5C6D7E8F90";

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private SQLiteDatabase db;
    private File file;
    private Connection savedConnection;
    private int statements;

    @Before
    public void setUp() throws Exception
    {
        savedConnection = OrmaDatabase.sqldb;
        file = new File(folder.getRoot(), "main.db");
        open();
        // The tables the marks point into, as the app has them (their ids only).
        db.execSQL("CREATE TABLE IF NOT EXISTS `GroupMessage` (`id` INTEGER PRIMARY KEY AUTOINCREMENT)");
        db.execSQL("CREATE TABLE IF NOT EXISTS `Message` (`id` INTEGER PRIMARY KEY AUTOINCREMENT)");
        step();
    }

    @After
    public void tearDown()
    {
        OrmaDatabase.sqldb = savedConnection;
        if (db != null)
        {
            db.close();
        }
    }

    private void open()
    {
        db = SQLiteDatabase.openOrCreateDatabase(file, null);
        OrmaDatabase.sqldb = SqliteJdbcForTest.connection(db, () -> statements++);
    }

    /** The version step of the app (MainActivity: run_multi_sql, one statement after another). */
    private void step()
    {
        for (final String one : ChatBadgeBook.SCHEMA_SQL.split(";"))
        {
            if (!one.trim().isEmpty())
            {
                db.execSQL(one);
            }
        }
    }

    private void restart()
    {
        db.close();
        open();
    }

    private void messages(final String table, final long... ids)
    {
        for (final long id : ids)
        {
            db.execSQL("INSERT OR IGNORE INTO `" + table + "` (`id`) VALUES (?)", new Object[]{id});
        }
    }

    private static ChatBadgeBook bookOnTheDatabase()
    {
        return new ChatBadgeBook(new ChatBadgeBook.DatabaseStore(), Runnable::run);
    }

    private int rowsOfMarks()
    {
        try (Cursor c = db.rawQuery("SELECT COUNT(*) FROM `" + ChatBadgeBook.TABLE + "`", null))
        {
            c.moveToFirst();
            return c.getInt(0);
        }
    }

    // ---- the store ----

    @Test
    public void theMarksOfTheChatListComeBackAfterARestart()
    {
        messages("GroupMessage", 11, 12, 13);
        messages("Message", 21, 22);
        final String group = ChatBadgeBook.groupChat(GROUP);
        final String person = ChatBadgeBook.friendChat(PERSON);
        final ChatBadgeBook before = bookOnTheDatabase();
        before.addMention(group, 12, 1200L, MEMBER);
        before.addMention(group, 13, 1300L, MEMBER);
        before.reactionChanged(group, 11, 1100L, true, MEMBER, false, "👍");
        before.reactionChanged(person, 21, 2100L, true, PERSON, false, "❤️");
        before.reactionChanged(person, 22, 2200L, true, PERSON, false, "😂");
        // A change of emoji replaces the row; one seen goes.
        before.reactionChanged(person, 22, 2200L, true, PERSON, false, "🔥");
        before.seen(group, Collections.singletonList(ChatBadgeBook.entryOf(13)));
        assertEquals(4, rowsOfMarks());
        final ChatBadges.Summary groupBefore = before.summary(group);
        final ChatBadges.Summary personBefore = before.summary(person);

        restart();
        final ChatBadgeBook after = bookOnTheDatabase();
        assertEquals(groupBefore, after.summary(group));
        assertEquals(personBefore, after.summary(person));
        assertEquals(1, after.summary(group).mentions);
        assertEquals(ChatBadgeBook.entryOf(12), after.summary(group).mentionTarget);
        assertEquals(1, after.summary(group).reactions);
        assertEquals(2, after.summary(person).reactions);
        assertEquals("the newest emoji", "🔥", after.summary(person).emoji);
        assertEquals(ChatBadgeBook.entryOf(21), after.summary(person).reactionTarget);
    }

    @Test
    public void whatClearsAMarkClearsItsRow()
    {
        messages("GroupMessage", 11, 12);
        messages("Message", 21);
        final String group = ChatBadgeBook.groupChat(GROUP);
        final String person = ChatBadgeBook.friendChat(PERSON);
        final ChatBadgeBook book = bookOnTheDatabase();
        book.addMention(group, 11, 1100L, MEMBER);
        book.reactionChanged(group, 12, 1200L, true, MEMBER, false, "👍");
        book.reactionChanged(person, 21, 2100L, true, PERSON, false, "❤️");
        assertEquals(3, rowsOfMarks());
        // Taken back before it was seen.
        book.reactionChanged(group, 12, 1200L, true, MEMBER, false, null);
        assertEquals(2, rowsOfMarks());
        book.clear(group);
        assertEquals(1, rowsOfMarks());
        book.dropActor(PERSON);
        assertEquals(0, rowsOfMarks());
        book.addMention(group, 11, 1100L, MEMBER);
        book.clearAll();
        assertEquals(0, rowsOfMarks());
        restart();
        assertTrue(bookOnTheDatabase().summary(group).isEmpty());
    }

    @Test
    public void theMarksOfMessagesThatWentUntoldGoAtTheStart()
    {
        messages("GroupMessage", 11);
        messages("Message", 21);
        final String group = ChatBadgeBook.groupChat(GROUP);
        final String person = ChatBadgeBook.friendChat(PERSON);
        final ChatBadgeBook book = bookOnTheDatabase();
        book.addMention(group, 11, 1100L, MEMBER);
        book.addMention(group, 15, 1500L, MEMBER);
        book.reactionChanged(person, 21, 2100L, true, PERSON, false, "❤️");
        book.reactionChanged(person, 25, 2500L, true, PERSON, false, "❤️");
        assertEquals(4, rowsOfMarks());
        restart();
        final ChatBadgeBook after = bookOnTheDatabase();
        assertEquals(1, after.summary(group).mentions);
        assertEquals(1, after.summary(person).reactions);
        assertEquals(2, rowsOfMarks());
    }

    @Test
    public void theStepOfTheDatabaseAddsTheTableEmptyAndRunsTwiceUnharmed() throws Exception
    {
        step();
        final List<String> columns = new ArrayList<>();
        try (Cursor c = db.rawQuery("PRAGMA table_info(`" + ChatBadgeBook.TABLE + "`)", null))
        {
            while (c.moveToNext())
            {
                columns.add(c.getString(1));
            }
        }
        assertEquals(java.util.Arrays.asList("id", "chat_key", "message_id", "kind", "actor", "emoji", "message_ms"),
                     columns);
        assertEquals("nothing is backfilled (rule 2.1.8, 2.2.8)", 0, rowsOfMarks());
        final String main = new String(Files.readAllBytes(new File(JAVA + "MainActivity.java").toPath()),
                                       StandardCharsets.UTF_8);
        // The step of the marks is 10251; later steps may follow it (10252 adds AutoDeleteBook's table).
        assertTrue(main.contains("if (new_version == 10251) {\n            run_multi_sql(ChatBadgeBook.SCHEMA_SQL);"));
        final Matcher version = Pattern.compile("ORMA_CURRENT_DB_SCHEMA_VERSION = (\\d+);").matcher(main);
        assertTrue(version.find());
        assertTrue("the database has the step of the marks", Integer.parseInt(version.group(1)) >= 10251);
    }

    @Test
    public void aRowIsReadWhateverIntegerTheDriverGives()
    {
        final ChatBadgeBook.Kept small = ChatBadgeBook.keptOf(new Object[]{"g:x", 7, 2, MEMBER, "", 70});
        assertEquals(ChatBadges.Kind.MENTION, small.mark.kind);
        assertEquals("7", small.mark.entry);
        assertEquals(70L, small.mark.messageMs);
        final ChatBadgeBook.Kept large = ChatBadgeBook.keptOf(new Object[]{"f:y", 7_000_000_000L, 1L, PERSON, "❤️",
                                                                           1_700_000_000_000L});
        assertEquals(ChatBadges.Kind.REACTION, large.mark.kind);
        assertEquals("7000000000", large.mark.entry);
        assertNull("a kind this version does not know", ChatBadgeBook.keptOf(new Object[]{"g:x", 7, 9, "", "", 0}));
    }

    @Test
    public void noDatabaseNoMarksAndNoCrash()
    {
        OrmaDatabase.sqldb = null;
        final ChatBadgeBook book = bookOnTheDatabase();
        book.addMention(ChatBadgeBook.groupChat(GROUP), 11, 1100L, MEMBER);
        assertEquals("memory still counts", 1, book.summary(ChatBadgeBook.groupChat(GROUP)).mentions);
    }

    @Test
    public void aRowOfTheListReadsMemoryOnly()
    {
        messages("GroupMessage", 11);
        bookOnTheDatabase().addMention(ChatBadgeBook.groupChat(GROUP), 11, 1100L, MEMBER);
        restart();
        final ChatBadgeBook book = bookOnTheDatabase();
        statements = 0;
        for (int i = 0; i < 1000; i++)
        {
            book.summary(ChatBadgeBook.groupChat(GROUP));
            book.summary(ChatBadgeBook.friendChat(PERSON));
        }
        // The start: the prune of each kind of chat and one read of the marks, never more.
        assertEquals(ChatBadgeBook.PRUNE_SQL.length + 1, statements);
    }

    // ---- the places of a group (KHANDAQ, GRP-16, docs/DESIGN-group-topics.md §5 and 12.15) ----

    private static final String LESSONS = "91afa260d5159acd";
    private static final String QUESTIONS = "71ff5caae09d3612";

    /**
     * Each place of a group keeps its own marks, General the group's of before; the row of the group and its feed show
     * those of every place together: the counts summed, the target the first in the log, the emoji the newest that
     * came, after a restart too.
     */
    @Test
    public void theRowOfAGroupShowsTheMarksOfEveryPlaceOfItTogether()
    {
        messages("GroupMessage", 11, 12, 13, 14, 15);
        final String group = ChatBadgeBook.groupChat(GROUP);
        final String lessons = ChatBadgeBook.groupChat(GROUP + "#" + LESSONS);
        final String questions = ChatBadgeBook.groupChat(GROUP + "#" + QUESTIONS);
        final String every = group + "#*";
        final ChatBadgeBook book = bookOnTheDatabase();
        book.addMention(lessons, 12, 1200L, MEMBER);
        book.addMention(group, 13, 1300L, MEMBER);
        book.reactionChanged(questions, 11, 1100L, true, MEMBER, false, "👍");
        book.reactionChanged(group, 14, 1400L, true, MEMBER, false, "❤️");
        assertEquals(1, book.summary(group).mentions);
        assertEquals(1, book.summary(group).reactions);
        assertEquals(1, book.summary(lessons).mentions);
        assertEquals(0, book.summary(lessons).reactions);
        final ChatBadges.Summary all = book.summary(every);
        assertEquals(2, all.mentions);
        assertEquals(2, all.reactions);
        assertEquals(ChatBadgeBook.entryOf(12), all.mentionTarget);
        assertEquals(ChatBadgeBook.entryOf(11), all.reactionTarget);
        assertEquals("the newest that came", "❤️", all.emoji);
        // A mark of a topic that comes last is the newest of them all.
        book.reactionChanged(questions, 15, 1500L, true, MEMBER, false, "🔥");
        final ChatBadges.Summary later = book.summary(every);
        assertEquals("🔥", later.emoji);
        assertEquals(3, later.reactions);

        restart();
        final ChatBadgeBook after = bookOnTheDatabase();
        assertEquals(later, after.summary(every));
        assertEquals(1, after.summary(lessons).mentions);
        assertEquals(1, after.summary(group).reactions);
    }

    /**
     * What is done to every place of a group is done to each one: a mark seen or gone in its feed; and the group's
     * chat cleared (its history cleared, the group deleted or left) takes the marks of its topics and their rows along.
     */
    @Test
    public void whatIsDoneToEveryPlaceOfAGroupIsDoneToEachOne()
    {
        messages("GroupMessage", 11, 12, 13, 14);
        messages("Message", 21);
        final String group = ChatBadgeBook.groupChat(GROUP);
        final String lessons = ChatBadgeBook.groupChat(GROUP + "#" + LESSONS);
        final String questions = ChatBadgeBook.groupChat(GROUP + "#" + QUESTIONS);
        final String every = group + "#*";
        final String person = ChatBadgeBook.friendChat(PERSON);
        final ChatBadgeBook book = bookOnTheDatabase();
        book.addMention(lessons, 11, 1100L, MEMBER);
        book.addMention(questions, 12, 1200L, MEMBER);
        book.reactionChanged(lessons, 13, 1300L, true, MEMBER, false, "👍");
        book.addMention(group, 14, 1400L, MEMBER);
        book.reactionChanged(person, 21, 2100L, true, PERSON, false, "❤️");
        // Seen in the feed: seen in its topic.
        book.seen(every, Collections.singletonList(ChatBadgeBook.entryOf(11)));
        assertEquals(0, book.summary(lessons).mentions);
        assertEquals(2, book.summary(every).mentions);
        // Gone from the feed: gone from its topic.
        book.drop(every, ChatBadgeBook.entryOf(13));
        assertTrue(book.summary(lessons).isEmpty());
        assertEquals(3, rowsOfMarks());
        // The group's chat cleared: the marks of its topics go with it, and their rows; a person's stay.
        book.clear(group);
        assertTrue(book.summary(every).isEmpty());
        assertTrue(book.summary(questions).isEmpty());
        assertEquals(1, rowsOfMarks());
        restart();
        final ChatBadgeBook after = bookOnTheDatabase();
        assertTrue(after.summary(every).isEmpty());
        assertEquals(1, after.summary(person).reactions);
    }

    /** The row of a group in the list of chats (AirRepository) asks for every place of it together. */
    @Test
    public void theRowOfAGroupInTheListOfChatsShowsTheMarksOfItsTopicsToo()
    {
        ChatBadgeBook.useStoreForTest(new ChatBadgesTest.MemoryStore());
        try
        {
            final ChatBadgeBook book = ChatBadgeBook.get();
            book.addMention(ChatBadgeBook.groupChat(GROUP + "#" + LESSONS), 12, 1200L, MEMBER);
            book.reactionChanged(ChatBadgeBook.friendChat(PERSON), 21, 2100L, true, PERSON, false, "👍");
            final ChatBadges.Summary row = ChatBadgeBook.summaryOf(AirRepository.GROUP_PREFIX + GROUP);
            assertEquals(1, row.mentions);
            assertEquals(ChatBadgeBook.entryOf(12), row.mentionTarget);
            assertEquals(0, row.reactions);
            assertEquals(1, ChatBadgeBook.summaryOf(AirRepository.FRIEND_PREFIX + PERSON).reactions);
        }
        finally
        {
            ChatBadgeBook.useStoreForTest(null);
        }
    }

    // ---- where the app tells the book ----

    private static String source(final String name) throws Exception
    {
        return new String(Files.readAllBytes(new File(JAVA + name).toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void theAppTellsTheBookWhereItStoresAndDeletes() throws Exception
    {
        final Map<String, String[]> calls = new HashMap<>();
        calls.put("HelperMessageReaction.java", new String[]{
                // KHANDAQ (task 27): a reaction the rules hide marks nothing (KhandaqEmojiShown).
                "ChatBadgeBook.friendReactionChanged(m, actor, given && KhandaqEmojiShown.offered(emoji) ? emoji"
                + " : null);",
                // KHANDAQ (MSG-46): in a group only a reaction that shows anew marks the chat.
                "ChatBadgeBook.groupReactionChanged(gm, ours, actor,\n"
                + "                                                   given && KhandaqEmojiShown.offered(emoji) ? emoji"
                + " : null);"});
        calls.put("HelperGroup.java", new String[]{
                "long row_id = orma.insertIntoGroupMessage(m);\n"
                + "        // KHANDAQ (task 19 B): an unread mention of us, by our key, whichever way the message came.\n"
                + "        ChatBadgeBook.groupMessageStored(m, row_id);",
                "ChatBadgeBook.chatGone(ChatBadgeBook.groupChat(group_identifier));"});
        calls.put("HelperMessageEdit.java", new String[]{"ChatBadgeBook.groupMessageEdited(gm);"});
        calls.put("HelperMessageDelete.java", new String[]{"ChatBadgeBook.friendMessageGone(m.tox_friendpubkey, m.id);",
                                                           "ChatBadgeBook.groupMessageGone(gm.group_identifier, gm.id);"});
        calls.put("MainActivity.java", new String[]{"ChatBadgeBook.friendMessageGone(m_to_delete.tox_friendpubkey",
                                                    "ChatBadgeBook.groupMessageGone(m_to_delete.group_identifier"});
        calls.put("AirChatPanel.java", new String[]{"ChatBadgeBook.friendMessageGone(m.tox_friendpubkey, m.id);"});
        calls.put("HelperFiletransfer.java", new String[]{"ChatBadgeBook.friendMessageGone(m.tox_friendpubkey, m.id);"});
        calls.put("GroupOutgoingCopy.java", new String[]{"ChatBadgeBook.groupMessageGone(m.group_identifier, m.id);"});
        calls.put("HelperFriend.java", new String[]{"ChatBadgeBook.chatGone(ChatBadgeBook.friendChat(friend_pubkey));"});
        calls.put("AirGroupDossierActivity.java", new String[]{"ChatBadgeBook.chatGone(ChatBadgeBook.groupChat(id));"});
        calls.put("ImportSwap.java", new String[]{"ChatBadgeBook.everythingGone();"});
        calls.put("AirRepository.java", new String[]{
                "entries.set(i, entries.get(i).withBadges(ChatBadgeBook.summaryOf(entries.get(i).id)));"});
        for (final Map.Entry<String, String[]> one : calls.entrySet())
        {
            final String code = source(one.getKey());
            for (final String call : one.getValue())
            {
                assertTrue(one.getKey() + ": " + call, code.contains(call));
            }
        }
        // The import of a .tox file over this one, at the start after it (ImportSwap, W8b). A restored backup (PRF-02)
        // replaces the database file whose ChatBadgeMark table holds the marks: it brings its own, and nothing is left
        // to clear.
        final String swap = source("ImportSwap.java");
        assertEquals(1, swap.split(Pattern.quote("ChatBadgeBook.everythingGone();"), -1).length - 1);
        // Every message of a group is stored in one place, whatever brought it (live, a relay, the history sync).
        final String group = source("HelperGroup.java");
        assertEquals(1, group.split(Pattern.quote("orma.insertIntoGroupMessage("), -1).length - 1);
    }
}
