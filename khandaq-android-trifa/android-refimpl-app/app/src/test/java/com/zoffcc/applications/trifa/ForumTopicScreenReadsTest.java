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
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.SQLiteMode;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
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

    /**
     * KHANDAQ (12.15, rule 51): a message chosen in the gallery of the dossier alone opens in the place it stands in,
     * read by its id, the primary key, in one statement: a topic's row in its topic, General's in General, and a row
     * not here (gone since) in General.
     */
    @Test
    public void a_message_chosen_in_the_gallery_of_the_dossier_alone_opens_in_its_own_place()
    {
        statements[0] = 0;
        assertEquals(ForumTopicPlace.ofTopic(LESSONS), ForumTopicScreens.placeOfRow(rowId(597)));
        assertEquals(1, statements[0]);
        assertEquals(ForumTopicPlace.ofTopic(QUESTIONS), ForumTopicScreens.placeOfRow(rowId(598)));
        assertEquals(ForumTopicPlace.GENERAL, ForumTopicScreens.placeOfRow(rowId(599)));
        assertEquals(ForumTopicPlace.GENERAL, ForumTopicScreens.placeOfRow(Long.MAX_VALUE));
        final String plan = AppSchemaForTest.plan(db, ForumTopicScreens.PLACE_OF_ROW_SQL, String.valueOf(rowId(597)));
        assertTrue(plan, plan.matches("SEARCH (TABLE )?GroupMessage USING INTEGER PRIMARY KEY \\(rowid=\\?\\)"));
    }

    /**
     * KHANDAQ (MED-29, rule 51): a message chosen in the gallery over General or a topic, which its log does not hold,
     * is read for its place by the same one statement: the place it stands in, or none for a row not here (gone since),
     * which is said not here rather than opening General.
     */
    @Test
    public void a_message_chosen_in_the_gallery_over_a_place_is_read_for_its_place_or_none_when_it_is_not_here()
    {
        statements[0] = 0;
        assertEquals(ForumTopicPlace.ofTopic(LESSONS), ForumTopicScreens.placeOfRowIfHere(rowId(597)));
        assertEquals(1, statements[0]);
        assertEquals(ForumTopicPlace.ofTopic(QUESTIONS), ForumTopicScreens.placeOfRowIfHere(rowId(598)));
        assertEquals(ForumTopicPlace.GENERAL, ForumTopicScreens.placeOfRowIfHere(rowId(599)));
        assertNull(ForumTopicScreens.placeOfRowIfHere(Long.MAX_VALUE));
    }

    private long rowId(final int i)
    {
        return AppSchemaForTest.number(db, "SELECT id FROM GroupMessage WHERE group_identifier = ? AND text = ?", GROUP,
                                       "row " + i);
    }

    /**
     * KHANDAQ (task 31, 12.15): an unread message past its auto-delete end is no unread of its place, as it is none of
     * its group's in the list of chats (AutoDeleteGroup.unread): the unread of the places of a group add up to its own.
     */
    @Test
    public void an_unread_message_past_its_auto_delete_end_is_no_unread_of_its_place()
    {
        for (final String one : AutoDeleteBook.SCHEMA_SQL.split(";"))
        {
            if (!one.trim().isEmpty())
            {
                db.execSQL(one);
            }
        }
        final AutoDeleteBook.Store kept = AutoDeleteFriend.store;
        final AutoDeleteBook.DatabaseStore ends = new AutoDeleteBook.DatabaseStore();
        AutoDeleteFriend.useStoreForTest(ends);
        try
        {
            final long now = System.currentTimeMillis();
            // The last unread row of Lessons ended a second ago; one of Questions ends tomorrow.
            ends.putEnd(AutoDeleteBook.groupChat(GROUP), rowId(597), now - 1_000L, true);
            ends.putEnd(AutoDeleteBook.groupChat(GROUP), rowId(598), now + 86_400_000L, true);
            final Map<String, Integer> unread = ForumTopicScreens.unreadByPlace(GROUP);
            assertEquals(Integer.valueOf(UNREAD_OF_A_PLACE), unread.get(ForumTopicRules.GENERAL));
            assertEquals(Integer.valueOf(UNREAD_OF_A_PLACE - 1), unread.get(LESSONS));
            assertEquals(Integer.valueOf(UNREAD_OF_A_PLACE), unread.get(QUESTIONS));
            ChatListUiHelper.invalidate_unread_count_group(GROUP);
            assertEquals(UNREAD_ROWS - 1, ChatListUiHelper.cached_group_unread_count(GROUP));
        }
        finally
        {
            AutoDeleteFriend.useStoreForTest(kept);
            ChatListUiHelper.invalidate_unread_count_group(GROUP);
        }
    }

    private static final long NOW_S = T / 1000L;

    private static ForumTopicListRules.Topic topic(final String icon, final boolean closed, final long namedS,
                                                   final long stateS)
    {
        final byte[] opener = new byte[32];
        java.util.Arrays.fill(opener, (byte) 0x22);
        return new ForumTopicListRules.Topic(NOW_S, opener, namedS, icon.getBytes(StandardCharsets.UTF_8),
                                             "Lessons".getBytes(StandardCharsets.UTF_8), stateS, closed);
    }

    /** The group's row, muted until {@code mutedUntil}, Lessons held, and a name on its members' rows. */
    private void listed(final long mutedUntil)
    {
        final ContentValues group = new ContentValues(AppSchemaForTest.required(db, "GroupDB"));
        group.put("group_identifier", GROUP);
        group.put("muted_until", mutedUntil);
        assertTrue(db.insert("GroupDB", null, group) != -1);
        db.execSQL("UPDATE GroupMessage SET tox_group_peername = 'Amina'");
        db.execSQL(ForumTopicBook.SCHEMA_SQL);
        ForumTopicScreens.heldChanged(null);
        ForumTopicBook.offer(GROUP, LESSONS, topic("\uD83D\uDCDA", false, NOW_S, NOW_S));
    }

    private static ForumTopicScreens.ListRead list()
    {
        return ForumTopicScreens.readList(new GroupRelayedHistoryTest.AppStrings(RuntimeEnvironment.getApplication()),
                                          GROUP, "Group");
    }

    private static AirModel.Entry lessons(final ForumTopicScreens.ListRead read)
    {
        for (final AirModel.Entry entry : read.entries)
        {
            if (entry.id.equals(ForumTopicScreens.entryId(GROUP, LESSONS)))
            {
                return entry;
            }
        }
        throw new AssertionError("no row of Lessons in " + read.entries);
    }

    /**
     * KHANDAQ (12.15, rule 67): every row of the list of topics shows the mute of its group, as the row of the group in
     * the list of chats does: the group's mute holds back the notifications of every place of it.
     */
    @Test
    public void every_row_of_the_list_of_topics_shows_the_mute_of_its_group()
    {
        listed(ChatMute.FOREVER);
        try
        {
            final ForumTopicScreens.ListRead muted = list();
            assertEquals(3, muted.entries.size());
            for (final AirModel.Entry entry : muted.entries)
            {
                assertTrue(entry.id, entry.muted);
            }
            db.execSQL("UPDATE GroupDB SET muted_until = 0 WHERE group_identifier = ?", new Object[]{GROUP});
            for (final AirModel.Entry entry : list().entries)
            {
                assertFalse(entry.id, entry.muted);
            }
        }
        finally
        {
            ForumTopicBook.forget(GROUP);
            ForumTopicPlaces.everythingGone();
            ForumTopicScreens.heldChanged(null);
        }
    }

    /**
     * KHANDAQ (rule 67): the row of a topic shows the mute of its own while it holds, as it shows the group's;
     * General's row has none of its own, only the group's. A mute for a time ends by itself: the list says when to
     * read itself again, at the earliest end still ahead of a mute it shows, and at none for a mute for good.
     */
    @Test
    public void a_topic_shows_its_own_mute_until_it_ends_and_general_the_groups_alone() throws Exception
    {
        listed(0L);
        try
        {
            final long nowS = ChatMute.nowSec();
            ForumTopicMuteTest.muteHere(db, GROUP, LESSONS, nowS + 3600L);
            ForumTopicMuteTest.muteHere(db, GROUP, QUESTIONS, ChatMute.FOREVER);
            final ForumTopicScreens.ListRead own = list();
            assertEquals(3, own.entries.size());
            assertFalse("General", entry(own, ForumTopicRules.GENERAL).muted);
            assertTrue("Lessons", entry(own, LESSONS).muted);
            assertTrue("a topic not held", entry(own, QUESTIONS).muted);
            assertEquals((nowS + 3600L) * 1000L, nextMuteEndMs(own));

            ForumTopicMuteTest.muteHere(db, GROUP, LESSONS, nowS - 1L);
            final ForumTopicScreens.ListRead ended = list();
            assertFalse("its time is over", entry(ended, LESSONS).muted);
            assertTrue(entry(ended, QUESTIONS).muted);
            assertEquals("nothing ends by itself", 0L, nextMuteEndMs(ended));

            db.execSQL("UPDATE GroupDB SET muted_until = ? WHERE group_identifier = ?",
                       new Object[]{nowS + 600L, GROUP});
            final ForumTopicScreens.ListRead group = list();
            for (final AirModel.Entry entry : group.entries)
            {
                assertTrue(entry.id, entry.muted);
            }
            assertEquals((nowS + 600L) * 1000L, nextMuteEndMs(group));
        }
        finally
        {
            ForumTopicBook.forget(GROUP);
            ForumTopicPlaces.everythingGone();
            ForumTopicScreens.heldChanged(null);
        }
    }

    private static AirModel.Entry entry(final ForumTopicScreens.ListRead read, final String placeKey)
    {
        for (final AirModel.Entry entry : read.entries)
        {
            if (entry.id.equals(ForumTopicScreens.entryId(GROUP, placeKey)))
            {
                return entry;
            }
        }
        throw new AssertionError("no row of " + placeKey + " in " + read.entries);
    }

    /** When the list reads itself again for a mute that ends, in ms; 0 for never. */
    private static long nextMuteEndMs(final ForumTopicScreens.ListRead read) throws Exception
    {
        final java.lang.reflect.Field field = ForumTopicScreens.ListRead.class.getDeclaredField("nextMuteEndMs");
        field.setAccessible(true);
        return field.getLong(read);
    }

    /**
     * KHANDAQ (12.15): a topic closed, or given another icon, with no message since, draws its row again: what the row
     * draws of its own (its glyph, its lock) is part of what makes it the same row (AirModel.Entry.sameRow), as its
     * title is.
     */
    @Test
    public void a_topic_closed_or_given_another_icon_draws_its_row_again()
    {
        listed(0L);
        try
        {
            final AirModel.Entry open = lessons(list());
            assertTrue(open.sameRow(lessons(list())));
            ForumTopicBook.offer(GROUP, LESSONS, topic("\uD83D\uDCDA", true, NOW_S, NOW_S + 60L));
            final AirModel.Entry closed = lessons(list());
            assertFalse(open.sameRow(closed));
            ForumTopicBook.offer(GROUP, LESSONS, topic("\u2B50", true, NOW_S + 120L, NOW_S + 60L));
            assertFalse(closed.sameRow(lessons(list())));
        }
        finally
        {
            ForumTopicBook.forget(GROUP);
            ForumTopicPlaces.everythingGone();
            ForumTopicScreens.heldChanged(null);
        }
    }
}
