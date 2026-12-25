package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.sqlite.SQLiteDatabase;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md §5, §7 and 12.15): what the screens of a group with topics read and say
 * on Android. A group with topics opens on its list, unless Show as messages is on for it on this device or a text is
 * shared to it, which opens General; Show as messages is kept for the group and goes with it. The topics held are
 * read once and kept until what is held changes. A topic's title is display-safe, Unnamed topic for none; the row of a
 * group says the topic of its last message before its author; an event taken says its line in this device's words;
 * the rows of the list key their places; a tile shows a topic's icon or the first letter of its title. A row that
 * comes is read as it comes only where its place is on screen.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ForumTopicScreensTest
{
    /**
     * KHANDAQ (MED-29, 12.15 rule 51): where a message chosen in the gallery of the group opens from a screen whose log
     * does not hold it. The group as before and its feed show every row: it is theirs. General and a topic show their
     * own: a message of another place opens that place; one of theirs, or one not here, is theirs to say not here.
     */
    @Test
    public void a_message_from_the_gallery_opens_in_another_place_only_from_general_or_a_topic()
    {
        final ForumTopicPlace lessons = ForumTopicPlace.ofTopic("91afa260d5159acd");
        final ForumTopicPlace questions = ForumTopicPlace.ofTopic("71ff5caae09d3612");
        for (final ForumTopicPlace stands : new ForumTopicPlace[]{ForumTopicPlace.GENERAL, lessons, null})
        {
            assertNull(ForumTopicScreens.elsewhere(ForumTopicPlace.GROUP, stands));
            assertNull(ForumTopicScreens.elsewhere(ForumTopicPlace.FEED, stands));
        }
        assertEquals(lessons, ForumTopicScreens.elsewhere(ForumTopicPlace.GENERAL, lessons));
        assertEquals(ForumTopicPlace.GENERAL, ForumTopicScreens.elsewhere(lessons, ForumTopicPlace.GENERAL));
        assertEquals(questions, ForumTopicScreens.elsewhere(lessons, questions));
        assertNull(ForumTopicScreens.elsewhere(ForumTopicPlace.GENERAL, ForumTopicPlace.GENERAL));
        assertNull(ForumTopicScreens.elsewhere(lessons, ForumTopicPlace.ofTopic("91afa260d5159acd")));
        assertNull(ForumTopicScreens.elsewhere(lessons, null));
        assertNull(ForumTopicScreens.elsewhere(ForumTopicPlace.GENERAL, null));
    }

    private static final String GROUP = "00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff";
    private static final String OTHER = "ffeeddccbbaa99887766554433221100ffeeddccbbaa99887766554433221100";
    private static final String LESSONS = "91afa260d5159acd";
    private static final String QUESTIONS = "71ff5caae09d3612";
    private static final long NOW_S = 1_798_106_400L;

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private SQLiteDatabase db;
    private Connection sqldb;
    private Context context;

    @Before
    public void setUp()
    {
        // The app's strings, as a phone in English shows them (unit tests have no resources of the app).
        context = new GroupRelayedHistoryTest.AppStrings(RuntimeEnvironment.getApplication());
        db = SQLiteDatabase.openOrCreateDatabase(new File(folder.getRoot(), "main.db"), null);
        db.execSQL(ForumTopicBook.SCHEMA_SQL);
        sqldb = OrmaDatabase.sqldb;
        OrmaDatabase.sqldb = SqliteJdbcForTest.connection(db, () -> {
        });
        ForumTopicPlaces.everythingGone();
        ForumTopicScreens.heldChanged(null);
    }

    @After
    public void tearDown()
    {
        ForumTopicPlaces.everythingGone();
        ForumTopicScreens.heldChanged(null);
        MessagePins.prefs(context).edit().clear().commit();
        OrmaDatabase.sqldb = sqldb;
        db.close();
    }

    /**
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md section 5, rules 53 and 60): a topic takes nothing of ours only when
     * it is held closed and toxcore gives us a role that manages none: a member and an observer; a founder and a
     * moderator still write, and a role toxcore does not say yet writes as in a group. The role is asked only of a
     * topic closed.
     */
    @Test
    public void a_topic_closed_takes_nothing_of_a_member_and_all_of_a_manager()
    {
        final AtomicInteger asked = new AtomicInteger();
        final java.util.function.IntSupplier member = () -> {
            asked.incrementAndGet();
            return AirGroupModel.ROLE_USER;
        };
        assertFalse(ForumTopicScreens.closedTo(null, member));
        assertFalse(ForumTopicScreens.closedTo(topic("", "Lessons", false), member));
        assertEquals("no role asked of a topic not closed", 0, asked.get());
        final ForumTopicListRules.Topic closed = topic("", "Lessons", true);
        assertTrue(ForumTopicScreens.closedTo(closed, member));
        assertEquals(1, asked.get());
        assertTrue(ForumTopicScreens.closedTo(closed, () -> AirGroupModel.ROLE_OBSERVER));
        assertFalse(ForumTopicScreens.closedTo(closed, () -> AirGroupModel.ROLE_FOUNDER));
        assertFalse(ForumTopicScreens.closedTo(closed, () -> AirGroupModel.ROLE_MODERATOR));
        assertFalse(ForumTopicScreens.closedTo(closed, () -> AirGroupModel.ROLE_UNKNOWN));
        assertFalse(ForumTopicScreens.closedTo(closed, () -> 7));
    }

    /**
     * closedToUs reads the topics held as the screens do: from memory on the main thread, nothing while they are not
     * read; read off it. General, none and a topic not held are never closed; our role is the one the group's screens
     * read (AirLiveOverride here).
     */
    @Test
    public void a_topic_is_closed_to_us_by_what_is_held_and_the_role_we_have() throws Exception
    {
        final int[] role = {AirGroupModel.ROLE_USER};
        final AirLiveOverride.Source before = AirLiveOverride.source;
        AirLiveOverride.source = new AirLiveOverride.Source()
        {
            @Override
            public boolean ownsFriend(final String publicKey)
            {
                return false;
            }

            @Override
            public boolean ownsGroup(final String groupId)
            {
                return GROUP.equalsIgnoreCase(groupId);
            }

            @Override
            public boolean groupConnected(final String groupId)
            {
                return true;
            }

            @Override
            public int groupSelfRole(final String groupId)
            {
                return role[0];
            }

            @Override
            public String groupSelfPublicKey(final String groupId)
            {
                return null;
            }

            @Override
            public List<HelperGroup.GroupMemberDisplay> groupMembers(final String groupId)
            {
                return Collections.emptyList();
            }

            @Override
            public long[] groupCounts(final String groupId)
            {
                return new long[]{1, 0};
            }
        };
        final ExecutorService off = Executors.newSingleThreadExecutor();
        try
        {
            ForumTopicBook.offer(GROUP, LESSONS, topic("", "Lessons", true));
            // Not read yet: the main thread knows nothing of it; off it, it is read.
            assertFalse(ForumTopicScreens.closedToUs(GROUP, LESSONS));
            assertTrue(off.submit(() -> ForumTopicScreens.closedToUs(GROUP, LESSONS)).get(10, TimeUnit.SECONDS));
            assertTrue(ForumTopicScreens.closedToUs(GROUP, LESSONS));
            assertTrue(ForumTopicScreens.closedToUs(GROUP.toUpperCase(java.util.Locale.ROOT), LESSONS));
            role[0] = AirGroupModel.ROLE_MODERATOR;
            assertFalse(ForumTopicScreens.closedToUs(GROUP, LESSONS));
            role[0] = AirGroupModel.ROLE_USER;
            assertFalse(ForumTopicScreens.closedToUs(GROUP, QUESTIONS));
            assertFalse(ForumTopicScreens.closedToUs(GROUP, ForumTopicRules.GENERAL));
            assertFalse(ForumTopicScreens.closedToUs(GROUP, null));
            assertFalse(ForumTopicScreens.closedToUs(OTHER, LESSONS));
            assertFalse(ForumTopicScreens.closedToUs(null, LESSONS));
        }
        finally
        {
            off.shutdownNow();
            AirLiveOverride.source = before;
        }
    }

    private static ForumTopicListRules.Topic topic(final String icon, final String title, final boolean closed)
    {
        final byte[] opener = new byte[32];
        Arrays.fill(opener, (byte) 0x22);
        return new ForumTopicListRules.Topic(NOW_S, opener, NOW_S, icon.getBytes(StandardCharsets.UTF_8),
                                             title.getBytes(StandardCharsets.UTF_8), NOW_S, closed);
    }

    private static GroupMessage row(final String topic, final String text)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = GROUP;
        m.forum_topic = topic;
        m.text = text;
        return m;
    }

    @Test
    public void a_group_with_topics_opens_on_its_list_unless_show_as_messages_is_on_or_a_text_is_shared_to_it()
    {
        assertFalse(ForumTopicScreens.opensOnList(context, GROUP, null));
        assertNull(ForumTopicScreens.sharedPlace(GROUP, "a text"));
        ForumTopicPlaces.groupHasTopics(GROUP);
        assertTrue(ForumTopicScreens.opensOnList(context, GROUP, null));
        assertTrue(ForumTopicScreens.opensOnList(context, GROUP.toUpperCase(java.util.Locale.ROOT), ""));
        assertFalse(ForumTopicScreens.opensOnList(context, OTHER, null));
        assertFalse(ForumTopicScreens.opensOnList(context, null, null));
        // A text shared to it opens General, where it goes (decision 6).
        assertFalse(ForumTopicScreens.opensOnList(context, GROUP, "a text"));
        assertEquals(ForumTopicRules.GENERAL, ForumTopicScreens.sharedPlace(GROUP, "a text"));
        assertNull(ForumTopicScreens.sharedPlace(GROUP, null));
        assertNull(ForumTopicScreens.sharedPlace(GROUP, ""));
        // Show as messages, for the group on this device (decision 2).
        ForumTopicScreens.setShowsAsMessages(context, GROUP, true);
        assertTrue(ForumTopicScreens.showsAsMessages(context, GROUP));
        assertFalse(ForumTopicScreens.showsAsMessages(context, OTHER));
        assertFalse(ForumTopicScreens.opensOnList(context, GROUP, null));
        ForumTopicScreens.setShowsAsMessages(context, GROUP, false);
        assertFalse(ForumTopicScreens.showsAsMessages(context, GROUP));
        assertTrue(ForumTopicScreens.opensOnList(context, GROUP, null));
        // Off is kept as no key at all.
        assertFalse(MessagePins.prefs(context).contains(ForumTopicScreens.FEED_KEY_PREFIX + GROUP));
    }

    @Test
    public void a_row_that_comes_is_read_as_it_comes_only_where_its_place_is_on_screen()
    {
        final ForumTopicPlace lessons = ForumTopicPlace.ofTopic(LESSONS);
        final GroupMessage ofGeneral = unread(row(null, "general"));
        final GroupMessage ofLessons = unread(row(LESSONS, "lessons"));
        final GroupMessage ofQuestions = unread(row(QUESTIONS, "questions"));
        final GroupMessage ofAnother = unread(row(LESSONS, "another group"));
        ofAnother.group_identifier = OTHER;
        // General reads its own rows; a topic its own rows alone, those of another topic stay unread.
        assertTrue(ForumTopicScreens.readAsItComes(ofGeneral, ForumTopicPlace.GENERAL, GROUP));
        assertFalse(ForumTopicScreens.readAsItComes(ofLessons, ForumTopicPlace.GENERAL, GROUP));
        assertTrue(ForumTopicScreens.readAsItComes(ofLessons, lessons, GROUP.toUpperCase(java.util.Locale.ROOT)));
        assertFalse(ForumTopicScreens.readAsItComes(ofQuestions, lessons, GROUP));
        assertFalse(ForumTopicScreens.readAsItComes(ofGeneral, lessons, GROUP));
        assertFalse(ForumTopicScreens.readAsItComes(ofAnother, lessons, GROUP));
        // A paused screen, and a row read already, read nothing.
        assertFalse(ForumTopicScreens.readAsItComes(ofLessons, lessons, "-1"));
        assertFalse(ForumTopicScreens.readAsItComes(ofLessons, lessons, null));
        // The group and its feed read every row as before (GroupMessageListActivity.shows_every_row_of), not here.
        assertFalse(ForumTopicScreens.readAsItComes(ofLessons, ForumTopicPlace.FEED, GROUP));
        assertFalse(ForumTopicScreens.readAsItComes(ofGeneral, ForumTopicPlace.GROUP, GROUP));
        ofLessons.is_new = false;
        assertFalse(ForumTopicScreens.readAsItComes(ofLessons, lessons, GROUP));
    }

    private static GroupMessage unread(final GroupMessage m)
    {
        m.is_new = true;
        return m;
    }

    @Test
    public void show_as_messages_goes_with_its_group()
    {
        ForumTopicScreens.setShowsAsMessages(context, GROUP, true);
        ForumTopicScreens.setShowsAsMessages(context, OTHER, true);
        final SharedPreferences prefs = MessagePins.prefs(context);
        ForumTopicScreens.groupGone(prefs, GROUP.toUpperCase(java.util.Locale.ROOT));
        assertFalse(ForumTopicScreens.showsAsMessages(context, GROUP));
        assertTrue(ForumTopicScreens.showsAsMessages(context, OTHER));
    }

    @Test
    public void the_topics_held_are_read_once_and_again_after_what_is_held_changes()
    {
        assertNull(ForumTopicScreens.heldIfRead(GROUP));
        assertTrue(ForumTopicScreens.held(GROUP).isEmpty());
        ForumTopicBook.offer(GROUP, LESSONS, topic("\uD83D\uDCDA", "Lessons", false));
        // The offer told the screens: what was kept is read again.
        assertNull(ForumTopicScreens.heldIfRead(GROUP));
        final Map<String, ForumTopicListRules.Topic> held = ForumTopicScreens.held(GROUP);
        assertEquals(Collections.singleton(LESSONS), held.keySet());
        assertSame(held, ForumTopicScreens.heldIfRead(GROUP.toUpperCase(java.util.Locale.ROOT)));
        assertSame(held, ForumTopicScreens.held(GROUP));
        ForumTopicBook.offer(GROUP, QUESTIONS, topic("", "Questions", false));
        assertEquals(new HashSet<>(Arrays.asList(LESSONS, QUESTIONS)), ForumTopicScreens.held(GROUP).keySet());
        ForumTopicBook.forget(GROUP);
        assertNull(ForumTopicScreens.heldIfRead(GROUP));
        assertTrue(ForumTopicScreens.held(GROUP).isEmpty());
    }

    @Test
    public void a_title_is_display_safe_and_unnamed_topic_where_there_is_none()
    {
        final String unnamed = context.getString(R.string.forum_topic_unnamed);
        assertEquals(unnamed, ForumTopicScreens.title(context, null));
        assertEquals(unnamed, ForumTopicScreens.title(context, topic("", "   ", false)));
        assertEquals("Lessons", ForumTopicScreens.title(context, topic("", "Lessons", false)));
        assertEquals(HelperGroup.group_display_text("Les\u202Esons"),
                     ForumTopicScreens.title(context, topic("", "Les\u202Esons", false)));
        assertFalse(ForumTopicScreens.title(context, topic("", "Les\u202Esons", false)).contains("\u202E"));
        // The title of a place on screen: General's word; a topic's once the topics are read; none for the rest.
        assertEquals(context.getString(R.string.forum_topic_general),
                     ForumTopicScreens.titleIfRead(context, GROUP, ForumTopicPlace.GENERAL));
        assertNull(ForumTopicScreens.titleIfRead(context, GROUP, ForumTopicPlace.FEED));
        assertNull(ForumTopicScreens.titleIfRead(context, GROUP, ForumTopicPlace.GROUP));
        ForumTopicBook.offer(GROUP, LESSONS, topic("", "Lessons", false));
        assertNull(ForumTopicScreens.titleIfRead(context, GROUP, ForumTopicPlace.ofTopic(LESSONS)));
        ForumTopicScreens.held(GROUP);
        assertEquals("Lessons", ForumTopicScreens.titleIfRead(context, GROUP, ForumTopicPlace.ofTopic(LESSONS)));
        assertEquals(unnamed, ForumTopicScreens.titleIfRead(context, GROUP, ForumTopicPlace.ofTopic(QUESTIONS)));
    }

    @Test
    public void the_row_of_a_group_says_the_topic_of_its_last_message_then_its_author()
    {
        ForumTopicBook.offer(GROUP, LESSONS, topic("", "Lessons", false));
        assertEquals("Amina", ForumTopicScreens.previewAuthor(context, GROUP, row(null, "hi"), "Amina"));
        assertEquals(NameRules.isolate("Lessons") + ForumTopicScreens.TOPIC_AND_AUTHOR + NameRules.isolate("Amina"),
                     ForumTopicScreens.previewAuthor(context, GROUP, row(LESSONS, "hi"), "Amina"));
        // No author shown (a line of this device): the topic alone.
        assertEquals(NameRules.isolate("Lessons"), ForumTopicScreens.previewAuthor(context, GROUP, row(LESSONS, "hi"),
                                                                                  ""));
        // A topic not held: Unnamed topic.
        assertEquals(NameRules.isolate(context.getString(R.string.forum_topic_unnamed))
                     + ForumTopicScreens.TOPIC_AND_AUTHOR + NameRules.isolate("Amina"),
                     ForumTopicScreens.previewAuthor(context, GROUP, row(QUESTIONS, "hi"), "Amina"));
    }

    /**
     * Rule 42 (12.15): the row of a group this device knows no topics of says the author of its last message alone,
     * wherever that message stood: a group left here, whose topics went with it, as a group that never had any.
     */
    @Test
    public void the_row_of_a_group_with_no_topics_known_says_the_author_alone()
    {
        ForumTopicBook.offer(GROUP, LESSONS, topic("", "Lessons", false));
        ForumTopicPlaces.everythingGone();
        assertEquals("Amina", ForumTopicScreens.previewAuthor(context, GROUP, row(LESSONS, "hi"), "Amina"));
        assertEquals("", ForumTopicScreens.previewAuthor(context, GROUP, row(LESSONS, "hi"), ""));
    }

    @Test
    public void an_event_taken_says_its_line_in_the_words_of_this_device()
    {
        final GroupMessage created = row(LESSONS, ForumTopicRules.writeEvent(
                LESSONS, ForumTopicRules.OP_NEW, NOW_S, "\uD83D\uDCDA", "Lessons", "Nouveau sujet : %1",
                "Sujet sans nom", null));
        assertEquals("New topic: «Lessons»", ForumTopicScreens.eventLine(context, created));
        final GroupMessage renamed = row(LESSONS, ForumTopicRules.writeEvent(
                LESSONS, ForumTopicRules.OP_EDIT, NOW_S, "\uD83D\uDCDA", "Les\u202Esons", "%1", "?", null));
        assertEquals("Topic renamed: «" + HelperGroup.group_display_text("Les\u202Esons") + "»",
                     ForumTopicScreens.eventLine(context, renamed));
        // Close and open say the title held here, Unnamed topic before any is.
        final GroupMessage closed = row(LESSONS, ForumTopicRules.writeEvent(
                LESSONS, ForumTopicRules.OP_CLOSE, NOW_S, "", null, "%1", "?", "Old words"));
        assertEquals("Topic closed: «Unnamed topic»", ForumTopicScreens.eventLine(context, closed));
        ForumTopicBook.offer(GROUP, LESSONS, topic("", "Lessons", true));
        ForumTopicScreens.held(GROUP);
        assertEquals("Topic closed: «Lessons»", ForumTopicScreens.eventLine(context, closed));
        final GroupMessage opened = row(LESSONS, ForumTopicRules.writeEvent(
                LESSONS, ForumTopicRules.OP_OPEN, NOW_S, "", null, "%1", "?", null));
        assertEquals("Topic reopened: «Lessons»", ForumTopicScreens.eventLine(context, opened));
        // No event, no line.
        assertNull(ForumTopicScreens.eventLine(context, row(LESSONS, "a message")));
        assertNull(ForumTopicScreens.eventLine(null, created));
    }

    @Test
    public void each_row_of_the_list_keys_its_place()
    {
        assertEquals(ForumTopicRules.GENERAL, ForumTopicScreens.placeKey(null));
        assertEquals(ForumTopicRules.GENERAL, ForumTopicScreens.placeKey("not a topic"));
        assertEquals(LESSONS, ForumTopicScreens.placeKey(LESSONS));
        assertEquals("g:" + GROUP + "#" + LESSONS, ForumTopicScreens.entryId(GROUP, LESSONS));
        assertEquals(ForumTopicPlace.ofTopic(LESSONS),
                     ForumTopicScreens.placeOfEntry(ForumTopicScreens.entryId(GROUP, LESSONS)));
        assertSame(ForumTopicPlace.GENERAL,
                   ForumTopicScreens.placeOfEntry(ForumTopicScreens.entryId(GROUP, ForumTopicRules.GENERAL)));
        assertNull(ForumTopicScreens.placeOfEntry("g:" + GROUP));
        assertNull(ForumTopicScreens.placeOfEntry("f:" + GROUP + "#" + LESSONS));
        assertNull(ForumTopicScreens.placeOfEntry("g:" + GROUP + "#*"));
    }

    @Test
    public void a_tile_shows_the_icon_of_its_topic_or_the_first_letter_of_its_title()
    {
        assertEquals("\uD83D\uDCDA", ForumTopicScreens.glyph(topic("\uD83D\uDCDA", "Lessons", false), "Lessons"));
        assertEquals("L", ForumTopicScreens.glyph(topic("", "lessons", false), "lessons"));
        assertEquals("U", ForumTopicScreens.glyph(null, "Unnamed topic"));
        assertEquals("", ForumTopicScreens.firstLetter(null));
        assertEquals("", ForumTopicScreens.firstLetter("   "));
        assertEquals("Ö", ForumTopicScreens.firstLetter("  ödev"));
        assertEquals("\uD83D\uDE42", ForumTopicScreens.firstLetter("\uD83D\uDE42 smile"));
        // A letter and its mark are one.
        assertEquals("E\u0301", ForumTopicScreens.firstLetter("e\u0301cole"));
        assertEquals(R.string.forum_topic_event_new, ForumTopicScreens.eventWords(ForumTopicRules.OP_NEW));
        assertEquals(R.string.forum_topic_event_edit, ForumTopicScreens.eventWords(ForumTopicRules.OP_EDIT));
        assertEquals(R.string.forum_topic_event_close, ForumTopicScreens.eventWords(ForumTopicRules.OP_CLOSE));
        assertEquals(R.string.forum_topic_event_open, ForumTopicScreens.eventWords(ForumTopicRules.OP_OPEN));
    }

    /**
     * Decision 9 (12.15): an icon that another client gave a topic, up to 64 bytes (12.3, rule 6), shows as it came:
     * whole in the tile of its row of the list, read from the event and as held, and kept by our Rename, which offers
     * an icon of 64 bytes as one to keep; the header of the topic and the line of its event say its title alone.
     */
    @Test
    public void an_icon_of_64_bytes_from_another_client_shows_as_it_came()
    {
        final String scotland = "\uD83C\uDFF4\uDB40\uDC67\uDB40\uDC62\uDB40\uDC73\uDB40\uDC63\uDB40\uDC74\uDB40\uDC7F";
        final String wales = "\uD83C\uDFF4\uDB40\uDC67\uDB40\uDC62\uDB40\uDC77\uDB40\uDC6C\uDB40\uDC73\uDB40\uDC7F";
        final String icon = scotland + wales + "\uD83D\uDD4C\uD83C\uDF19";
        assertEquals(64, icon.getBytes(StandardCharsets.UTF_8).length);
        assertTrue(ForumTopicRules.iconOk(icon));
        assertFalse("past 64 bytes", ForumTopicRules.iconOk(icon + "\u2B50"));
        final String wire = "[KQ|tc|" + LESSONS + "|new|" + NOW_S + "|" + icon + "|TGVzc29ucw]\n"
                            + "New topic: \u00ABLessons\u00BB";
        final ForumTopicRules.EventRead read = ForumTopicRules.readEvent(wire);
        assertNotNull(read.reason, read.event);
        assertEquals(icon, read.event.icon);
        final byte[] author = new byte[32];
        Arrays.fill(author, (byte) 0x33);
        ForumTopicBook.offer(GROUP, LESSONS, ForumTopicListRules.ofEvent(read.event, author));
        final ForumTopicListRules.Topic held = ForumTopicScreens.held(GROUP).get(LESSONS);
        assertEquals(icon, held.iconText());
        final String glyph = ForumTopicScreens.glyph(held, ForumTopicScreens.title(context, held));
        assertEquals(icon, glyph);
        final AirTileView tile = new AirTileView(BubbleTokens.context(RuntimeEnvironment.getApplication(), 1f));
        tile.bind(AirTileView.Kind.TOPIC, glyph, 3);
        assertEquals(icon, String.valueOf(shownText(tile)));
        assertEquals("Lessons", ForumTopicScreens.titleIfRead(context, GROUP, ForumTopicPlace.ofTopic(LESSONS)));
        assertEquals("New topic: \u00ABLessons\u00BB", ForumTopicScreens.eventLine(context, row(LESSONS, wire)));
    }

    /** The words a view shows: those of the first text in it that is on screen; null for none. */
    private static CharSequence shownText(final View view)
    {
        if ((view instanceof TextView) && (view.getVisibility() == View.VISIBLE))
        {
            return ((TextView) view).getText();
        }
        if (view instanceof ViewGroup)
        {
            final ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++)
            {
                final CharSequence text = shownText(group.getChildAt(i));
                if (text != null)
                {
                    return text;
                }
            }
        }
        return null;
    }

    @Test
    public void the_newest_message_a_place_shows_is_the_latest_of_its_rows_shown()
    {
        final GroupMessage early = row(LESSONS, "early");
        early.sent_timestamp = 1_000L;
        early.rcvd_timestamp = 1_100L;
        early.tox_group_peer_pubkey = "AA".repeat(32);
        final GroupMessage late = row(LESSONS, "late");
        late.sent_timestamp = 2_000L;
        late.rcvd_timestamp = 2_100L;
        late.tox_group_peer_pubkey = "bb".repeat(32);
        assertSame(late, ForumTopicScreens.newestShown(Arrays.asList(late, early), Collections.emptySet()));
        assertSame(late, ForumTopicScreens.newestShown(Arrays.asList(early, late), Collections.emptySet()));
        // A member hidden here shows nothing (their key as the list of the hidden keeps it).
        assertSame(early, ForumTopicScreens.newestShown(Arrays.asList(late, early),
                                                        Collections.singleton("BB".repeat(32))));
        assertNull(ForumTopicScreens.newestShown(Collections.emptyList(), Collections.emptySet()));
        assertNull(ForumTopicScreens.newestShown(null, Collections.emptySet()));
    }
}
