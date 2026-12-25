package com.zoffcc.applications.trifa;

import android.content.ContentValues;
import android.database.sqlite.SQLiteDatabase;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.SQLiteMode;

import java.io.File;
import java.sql.Connection;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15), on the SQLite of Android with the app's schema: the read mark of
 * General clears the unread of General alone, a topic's the unread of that topic alone, and the group's every unread
 * of the group, as before; the unread of a group by place and the latest message of each of its topics are those of
 * the plain statements, read by the index of the unread and by the index of the rows of topics, without statistics
 * and after ANALYZE, which the unread of two groups shape; the newest message General and a topic show is the newest
 * of their own rows, read by one statement where it is among the first read.
 *
 * <p>The SQLite of Android (NATIVE), as UnreadIndexTest: Robolectric's LEGACY one may not make every index.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
public class ForumTopicScreenReadsTest
{
    private static final String GROUP = String.format(Locale.ROOT, "%064x", 0xB100L);
    private static final String OTHER = String.format(Locale.ROOT, "%064x", 0xB101L);
    private static final String LESSONS = "91afa260d5159acd";
    private static final String QUESTIONS = "71ff5caae09d3612";
    private static final String MEMBER = "A1".repeat(32);
    private static final long T = 1_798_106_400_000L;
    /** Rows of each group, one in three of each place; the last of them unread, as a phone keeps them. */
    private static final int ROWS = 600;
    private static final int UNREAD_ROWS = 120;
    private static final int UNREAD_OF_A_PLACE = UNREAD_ROWS / 3;

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private SQLiteDatabase db;
    private OrmaDatabase before;
    private Connection sqldb;
    private final int[] statements = {0};

    @Before
    public void open()
    {
        db = SQLiteDatabase.openOrCreateDatabase(new File(folder.getRoot(), "main.db"), null);
        AppSchemaForTest.create(db, AppSchemaForTest.version());
        before = TrifaToxService.orma;
        TrifaToxService.orma = new OrmaDatabase("", "", false);
        sqldb = OrmaDatabase.sqldb;
        OrmaDatabase.sqldb = SqliteJdbcForTest.connection(db, () -> statements[0]++);
        ChatListUiHelper.invalidate_group_last_message(GROUP);
        rows();
    }

    @After
    public void close()
    {
        ChatListUiHelper.invalidate_group_last_message(GROUP);
        OrmaDatabase.sqldb = sqldb;
        TrifaToxService.orma = before;
        if (db != null)
        {
            db.close();
        }
    }

    private static String topicOf(final int i)
    {
        switch (i % 3)
        {
            case 0:
                return LESSONS;
            case 1:
                return QUESTIONS;
            default:
                return null;
        }
    }

    private void rows()
    {
        db.beginTransaction();
        try
        {
            for (final String group : new String[]{GROUP, OTHER})
            {
                for (int i = 0; i < ROWS; i++)
                {
                    row(group, i, topicOf(i), i >= ROWS - UNREAD_ROWS);
                }
            }
            db.setTransactionSuccessful();
        }
        finally
        {
            db.endTransaction();
        }
    }

    private void row(final String group, final int i, final String topic, final boolean unread)
    {
        final ContentValues row = new ContentValues(AppSchemaForTest.required(db, "GroupMessage"));
        row.put("group_identifier", group);
        if (topic != null)
        {
            row.put("forum_topic", topic);
        }
        row.put("is_new", unread ? 1 : 0);
        row.put("direction", 0);
        row.put("TRIFA_MESSAGE_TYPE", 0);
        row.put("tox_group_peer_pubkey", MEMBER);
        row.put("msg_id_hash", String.format(Locale.ROOT, "%064x", (long) group.hashCode() * 0x10000L + i));
        row.put("text", "row " + i);
        row.put("sent_timestamp", T + 1_000L * i);
        row.put("rcvd_timestamp", T + 1_000L * i + 50L);
        assertTrue(db.insert("GroupMessage", null, row) > 0);
    }

    private long unread(final String group, final String topic)
    {
        final String unread = "SELECT count(*) FROM GroupMessage WHERE group_identifier = ? AND is_new = 1";
        return (topic == null) ? AppSchemaForTest.number(db, unread + " AND forum_topic IS NULL", group)
                               : AppSchemaForTest.number(db, unread + " AND forum_topic = ?", group, topic);
    }

    private void assertUnread(final long general, final long lessons, final long questions)
    {
        assertEquals(general, unread(GROUP, null));
        assertEquals(lessons, unread(GROUP, LESSONS));
        assertEquals(questions, unread(GROUP, QUESTIONS));
        // Another group's are its own.
        assertEquals(UNREAD_OF_A_PLACE, unread(OTHER, null));
        assertEquals(UNREAD_OF_A_PLACE, unread(OTHER, LESSONS));
        assertEquals(UNREAD_OF_A_PLACE, unread(OTHER, QUESTIONS));
    }

    @Test
    public void a_read_mark_of_general_or_a_topic_clears_the_unread_of_that_place_alone()
    {
        assertUnread(UNREAD_OF_A_PLACE, UNREAD_OF_A_PLACE, UNREAD_OF_A_PLACE);
        // As GroupMessageListFragment.read_log writes them, the place on screen first.
        TrifaToxService.orma.updateGroupMessage().group_identifierEq(GROUP).is_newUnread().forum_topicIsNull()
                .is_new(false).execute();
        assertUnread(0, UNREAD_OF_A_PLACE, UNREAD_OF_A_PLACE);
        TrifaToxService.orma.updateGroupMessage().group_identifierEq(GROUP).is_newUnread().forum_topicPlainEq(LESSONS)
                .is_new(false).execute();
        assertUnread(0, 0, UNREAD_OF_A_PLACE);
        // The group without topics, and the feed of one: every unread of the group.
        TrifaToxService.orma.updateGroupMessage().group_identifierEq(GROUP).is_newUnread().is_new(false).execute();
        assertUnread(0, 0, 0);
        assertEquals("the rows read before stay", 0L,
                     AppSchemaForTest.number(db, "SELECT count(*) FROM GroupMessage WHERE is_new NOT IN (0, 1)"));
    }

    @Test
    public void the_unread_by_place_and_the_latest_of_each_topic_are_read_by_their_indexes()
    {
        final Map<String, Integer> unread = new HashMap<>();
        unread.put(ForumTopicRules.GENERAL, UNREAD_OF_A_PLACE);
        unread.put(LESSONS, UNREAD_OF_A_PLACE);
        unread.put(QUESTIONS, UNREAD_OF_A_PLACE);
        assertEquals(unread, ForumTopicScreens.unreadByPlace(GROUP));
        assertEquals(unread, ForumTopicScreens.unreadByPlace(GROUP.toUpperCase(Locale.ROOT)));
        // The latest of each topic, General's apart, at the later of its two times.
        final Map<String, Long> latest = new HashMap<>();
        latest.put(LESSONS, T + 1_000L * 597 + 50L);
        latest.put(QUESTIONS, T + 1_000L * 598 + 50L);
        statements[0] = 0;
        assertEquals(latest, ForumTopicScreens.latestOfTopics(GROUP));
        assertEquals(1, statements[0]);
        for (final boolean analyzed : new boolean[]{false, true})
        {
            if (analyzed)
            {
                db.execSQL("ANALYZE");
            }
            // Both columns of the index of the unread, after ANALYZE too, with the unread of two groups: so asked, one
            // statement with GROUP BY had SQLite take the first column alone, every unread row of every group.
            final String byPlace = AppSchemaForTest.plan(db, ForumTopicScreens.UNREAD_SQL, GROUP);
            assertTrue(analyzed + ": " + byPlace, byPlace.matches(
                    "(SEARCH (TABLE )?GroupMessage USING INTEGER PRIMARY KEY \\(rowid=\\?\\) / LIST SUBQUERY 1 / )?"
                    + "SEARCH (TABLE )?GroupMessage USING (COVERING )?INDEX index_unread_on_GroupMessage "
                    + "\\(<expr>=\\? AND group_identifier=\\?\\)( / USE TEMP B-TREE FOR GROUP BY)?"));
            final String ofTopics = AppSchemaForTest.plan(db, ForumTopicScreens.LATEST_SQL, GROUP);
            assertTrue(analyzed + ": " + ofTopics, ofTopics.matches(
                    "SEARCH (TABLE )?GroupMessage USING COVERING INDEX index_forum_topic_on_GroupMessage "
                    + "\\(group_identifier=\\?\\)"));
        }
    }

    @Test
    public void the_newest_message_general_and_a_topic_show_is_the_newest_of_their_own_rows()
    {
        // The group's newest stands in a topic: General's is read from its own rows.
        row(GROUP, ROWS, LESSONS, true);
        ChatListUiHelper.invalidate_group_last_message(GROUP);
        final GroupMessage general = ForumTopicScreens.newestOfGeneral(GROUP, Collections.emptySet());
        assertEquals("row 599", general.text);
        statements[0] = 0;
        assertEquals("row 600", ForumTopicScreens.newestOfTopic(GROUP, LESSONS, Collections.emptySet()).text);
        assertEquals(1, statements[0]);
        assertEquals("row 598", ForumTopicScreens.newestOfTopic(GROUP, QUESTIONS, Collections.emptySet()).text);
        // The group's newest stands in General: it is General's.
        row(GROUP, ROWS + 1, null, true);
        ChatListUiHelper.invalidate_group_last_message(GROUP);
        assertEquals("row 601", ForumTopicScreens.newestOfGeneral(GROUP, Collections.emptySet()).text);
    }
}
