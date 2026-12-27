package com.zoffcc.applications.trifa;

import android.content.Context;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 69): the lines of this device stand in General of a group with
 * topics, whatever their words say. Each line is written as the app writes it, through the insert that places every
 * row of a group (HelperGroup.add_system_message_to_group_chat, and AutoDeleteGroup.setOwn for the line of our own
 * timer), and read back from the database: it stands in General, General and the feed show it, no topic does, and
 * General's row in the list may show it as its newest message. These tests pin what the code does already; that the
 * feed draws no title over a line and goes on with the run around it is ForumTopicFeedTitlesTest's.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ForumTopicServiceLinesTest
{
    private static final String GROUP = String.format(Locale.ROOT, "%064x", 0xB269L);
    private static final String LESSONS = "91afa260d5159acd";
    private static final String MEMBER = "A1".repeat(32);
    /** The name of the member in the lines: a word, not the name of a person. */
    private static final String NAME = "Reader";
    private static final String IN_THE_TOPIC = "The lesson is at five";
    private static final String IN_GENERAL = "See you there";

    private Context context;
    private OrmaDatabase ormaBefore;
    private Context contextBefore;
    private boolean linesShownBefore;
    private GroupMessageTombstones.Store tombstonesBefore;
    private InMemoryOrma db;
    private long topicTextId;
    private long generalTextId;

    @Before
    public void setUp()
    {
        // The app's strings, read from res/values: a unit test has no resources of the app.
        context = new GroupRelayedHistoryTest.AppStrings(RuntimeEnvironment.getApplication());
        ormaBefore = TrifaToxService.orma;
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        contextBefore = MainActivity.context_s;
        MainActivity.context_s = context;
        linesShownBefore = MainActivity.PREF__conference_show_system_messages;
        MainActivity.PREF__conference_show_system_messages = true;
        tombstonesBefore = HelperMessageDelete.GROUP_TOMBSTONES;
        HelperMessageDelete.GROUP_TOMBSTONES = new GroupMessageTombstones.Store(HelperMessageDelete.G_OPTS_ROWS);
        AutoDeleteFriend.useStoreForTest(new AutoDeleteBook.DatabaseStore());
        AutoDeleteGroup.useForTest(null, null, null, null);
        ForumTopicPlaces.useForTest(null);
        ForumTopicPlaces.everythingGone();
        ChatListUiHelper.invalidate_group_last_message(GROUP);

        // A member wrote into the topic, then into General, a minute ago: the group has topics here, each place a row.
        final long ms = System.currentTimeMillis() - 60_000L;
        topicTextId = member(ms, ForumTopicRules.writeBlock(LESSONS, IN_THE_TOPIC));
        generalTextId = member(ms + 1_000L, IN_GENERAL);
        final List<GroupMessage> rows = db.groupMessages.all();
        assertEquals(LESSONS, rows.get(0).forum_topic);
        assertNull(rows.get(1).forum_topic);
        assertTrue(ForumTopicPlaces.knowsTopicsOf(GROUP));
    }

    @After
    public void tearDown()
    {
        ChatListUiHelper.invalidate_group_last_message(GROUP);
        ForumTopicPlaces.everythingGone();
        AutoDeleteGroup.useForTest(null, null, null, null);
        AutoDeleteFriend.useStoreForTest(new AutoDeleteBook.DatabaseStore());
        HelperMessageDelete.GROUP_TOMBSTONES = tombstonesBefore;
        MainActivity.PREF__conference_show_system_messages = linesShownBefore;
        MainActivity.context_s = contextBefore;
        TrifaToxService.orma = ormaBefore;
    }

    /** Each line that names a member, of each kind of GroupSystemLine, as HelperGroup writes it (group_member_line). */
    @Test
    public void each_line_that_names_a_member_stands_in_general_and_no_topic_shows_it()
    {
        final List<String> written = new ArrayList<>();
        for (final GroupSystemLine.Kind kind : GroupSystemLine.Kind.values())
        {
            final List<GroupSystemLine.Arg> args = new ArrayList<>();
            args.add(GroupSystemLine.Arg.member(MEMBER, NAME));
            if (kind == GroupSystemLine.Kind.LEFT)
            {
                args.add(GroupSystemLine.Arg.exit(ToxVars.Tox_Group_Exit_Type.TOX_GROUP_EXIT_TYPE_QUIT.value));
            }
            final String line = GroupSystemLine.compose(GroupSystemLine.words(context), kind, args);
            assertNotNull(kind.name(), line);
            HelperGroup.add_system_message_to_group_chat(GROUP, line);
            written.add(line);
        }
        assertEquals(GroupSystemLine.Kind.values().length, written.size());
        assertTheLinesStandInGeneralAlone(written);
    }

    /** The lines of the group itself: made here, joined, who can join; and the line of our own timer. */
    @Test
    public void the_lines_of_the_group_and_of_our_own_timer_stand_in_general_and_no_topic_shows_them()
    {
        final List<String> written = new ArrayList<>();
        for (final String line : Arrays.asList(
                HelperGroup.group_created_line(false), HelperGroup.group_created_line(true),
                HelperGroup.group_joined_line(),
                HelperGroup.group_privacy_line(ToxVars.TOX_GROUP_PRIVACY_STATE.TOX_GROUP_PRIVACY_STATE_PUBLIC.value),
                HelperGroup.group_privacy_line(ToxVars.TOX_GROUP_PRIVACY_STATE.TOX_GROUP_PRIVACY_STATE_PRIVATE.value)))
        {
            assertNotNull(line);
            HelperGroup.add_system_message_to_group_chat(GROUP, line);
            written.add(line);
        }
        // A year: its name is a string, where the other periods are plurals, which AppStrings does not read.
        assertEquals(AutoDelete.OWN_SET, AutoDeleteGroup.setOwn(GROUP, AutoDelete.YEAR, false));
        written.add(AutoDeleteGroup.lineWords(context, AutoDelete.OWN_SET, AutoDelete.YEAR));
        assertTheLinesStandInGeneralAlone(written);
    }

    /**
     * With the service lines off (SET-04) a line goes into no place; the hint of a network that keeps the group out and
     * the lines of our own timer, set and off, are written all the same, and stand in General.
     */
    @Test
    public void with_the_service_lines_off_the_hint_and_our_timer_still_stand_in_general_alone()
    {
        MainActivity.PREF__conference_show_system_messages = false;
        final String joined = HelperGroup.group_joined_line();
        assertNotNull(joined);
        HelperGroup.add_system_message_to_group_chat(GROUP, joined);
        final String hint = context.getString(R.string.group_udp_blocked_hint);
        HelperGroup.add_system_message_to_group_chat(GROUP, hint, true);
        assertEquals(AutoDelete.OWN_SET, AutoDeleteGroup.setOwn(GROUP, AutoDelete.YEAR, false));
        assertEquals(AutoDelete.OWN_OFF, AutoDeleteGroup.setOwn(GROUP, 0L, false));
        assertTheLinesStandInGeneralAlone(Arrays.asList(
                hint, AutoDeleteGroup.lineWords(context, AutoDelete.OWN_SET, AutoDelete.YEAR),
                AutoDeleteGroup.lineWords(context, AutoDelete.OWN_OFF, 0L)));
    }

    /**
     * The words of the member's text in the topic, block and all, as a line: the text stands in the topic (setUp), the
     * line in General. General's row in the list shows the line as its newest message; the topic's row its own text.
     */
    @Test
    public void a_line_whose_words_begin_with_the_block_of_a_topic_stands_in_general()
    {
        final String words = ForumTopicRules.writeBlock(LESSONS, IN_THE_TOPIC);
        HelperGroup.add_system_message_to_group_chat(GROUP, words);
        assertTheLinesStandInGeneralAlone(Collections.singletonList(words));
        ChatListUiHelper.invalidate_group_last_message(GROUP);
        assertEquals(words, ForumTopicScreens.newestOfGeneral(GROUP, Collections.emptySet()).text);
        assertEquals(topicTextId, ForumTopicScreens.newestOfTopic(GROUP, LESSONS, Collections.emptySet()).id);
    }

    /**
     * The lines of this device stored are {@code written}, in their order, each in General; the feed shows every row,
     * General the member's text there and the lines, the topic the member's text there alone.
     */
    private void assertTheLinesStandInGeneralAlone(final List<String> written)
    {
        final List<GroupMessage> rows = db.groupMessages.all();
        final List<GroupMessage> lines = new ArrayList<>();
        final List<String> texts = new ArrayList<>();
        for (final GroupMessage row : rows)
        {
            if (TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY.equals(row.tox_group_peer_pubkey))
            {
                lines.add(row);
                texts.add(row.text);
            }
        }
        assertEquals(written, texts);
        for (final GroupMessage line : lines)
        {
            assertNull(line.text, line.forum_topic);
        }
        assertEquals(idsOf(rows), idsOf(ForumTopicPlace.FEED.shownOf(rows)));
        final List<Long> general = new ArrayList<>(Collections.singletonList(generalTextId));
        general.addAll(idsOf(lines));
        assertEquals(general, idsOf(ForumTopicPlace.GENERAL.shownOf(rows)));
        assertEquals(Collections.singletonList(topicTextId), idsOf(ForumTopicPlace.ofTopic(LESSONS).shownOf(rows)));
    }

    private static List<Long> idsOf(final List<GroupMessage> rows)
    {
        final List<Long> ids = new ArrayList<>();
        for (final GroupMessage row : rows)
        {
            ids.add(row.id);
        }
        return ids;
    }

    /** A text of the member, received live, through the insert every receive path ends in. */
    private static long member(final long ms, final String text)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = GROUP;
        m.tox_group_peer_pubkey = MEMBER;
        m.tox_group_peername = NAME;
        m.direction = 0;
        m.private_message = 0;
        m.is_new = true;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NONE.value;
        m.sent_timestamp = ms;
        m.rcvd_timestamp = ms;
        m.message_id_tox = String.format(Locale.ROOT, "%08x", ms & 0xFFFFFFFFL);
        m.text = text;
        final long id = HelperGroup.insert_into_group_message_db(m, false);
        assertTrue(id > 0L);
        return id;
    }
}
