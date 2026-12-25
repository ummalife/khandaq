package com.zoffcc.applications.trifa;

import android.content.Context;
import android.view.View;
import android.widget.FrameLayout;

import com.zoffcc.applications.sorm.GroupMessage;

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
import java.util.List;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md §5, decision 3): the feed of a group with topics draws the title of a
 * place over each run of its messages, General's word or a topic's title; a line of this device stands in no run, so
 * it neither begins one nor ends one, and a row looks back over a bounded number of rows for the run it goes on. The
 * row a run begins at says the title first, once, however often it is bound.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ForumTopicFeedTitlesTest
{
    private static final String GROUP = "00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff";
    private static final String LESSONS = "91afa260d5159acd";
    private static final String MEMBER = "A1".repeat(32);

    private Context context;

    @Before
    public void setUp()
    {
        // The app's strings, as a phone in English shows them (unit tests have no resources of the app).
        context = new GroupRelayedHistoryTest.AppStrings(RuntimeEnvironment.getApplication());
        ForumTopicScreens.heldChanged(null);
    }

    @After
    public void tearDown()
    {
        ForumTopicScreens.heldChanged(null);
    }

    private static GroupMessage row(final String topic)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = GROUP;
        m.forum_topic = topic;
        m.tox_group_peer_pubkey = MEMBER;
        return m;
    }

    private static GroupMessage line()
    {
        final GroupMessage m = row(null);
        m.tox_group_peer_pubkey = TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY;
        return m;
    }

    private ForumTopicFeedTitles titles(final List<GroupMessage> log)
    {
        return new ForumTopicFeedTitles(context, position -> (position < log.size()) ? log.get(position) : null);
    }

    @Test
    public void each_run_of_a_place_begins_under_its_title_and_a_line_of_this_device_stands_in_none()
    {
        final String general = context.getString(R.string.forum_topic_general);
        final String unnamed = context.getString(R.string.forum_topic_unnamed);
        final ForumTopicFeedTitles titles = titles(Arrays.asList(row(null), row(null), row(LESSONS), line(),
                                                                 row(LESSONS), row(null), null));
        assertEquals(general, titles.titleAt(0));
        assertNull(titles.titleAt(1));
        // A topic the screen holds no title of yet: Unnamed topic, as the list says it.
        assertEquals(unnamed, titles.titleAt(2));
        assertNull("no title over a line of this device", titles.titleAt(3));
        assertNull("the run goes on over it", titles.titleAt(4));
        assertEquals(general, titles.titleAt(5));
        assertNull(titles.titleAt(6));
        assertNull(titles.titleAt(-1));
        assertNull(titles.titleAt(7));
        // A line first: the row after it begins the first run.
        final ForumTopicFeedTitles after = titles(Arrays.asList(line(), row(null)));
        assertNull(after.titleAt(0));
        assertEquals(general, after.titleAt(1));
    }

    @Test
    public void a_row_looks_back_over_a_bounded_number_of_rows_for_its_run()
    {
        final List<GroupMessage> log = new ArrayList<>();
        log.add(row(LESSONS));
        for (int i = 0; i < 63; i++)
        {
            log.add(line());
        }
        log.add(row(LESSONS));
        assertNull("63 lines between", titles(log).titleAt(64));
        log.add(1, line());
        assertEquals("64 lines between", context.getString(R.string.forum_topic_unnamed), titles(log).titleAt(65));
    }

    @Test
    public void the_row_a_run_begins_at_says_the_title_first_once()
    {
        final String join = SpokenJoin.of(context).sentences;
        final String said = ForumTopicFeedTitles.spokenWith("Lessons", join, "Amina: hi");
        assertEquals(NameRules.isolate("Lessons") + join + "Amina: hi", said);
        assertNull("bound again", ForumTopicFeedTitles.spokenWith("Lessons", join, said));
        // The same words not isolated are the row's own.
        assertEquals(NameRules.isolate("Lessons") + join + "Lessons" + join + "hi",
                     ForumTopicFeedTitles.spokenWith("Lessons", join, "Lessons" + join + "hi"));

        final ForumTopicFeedTitles titles = titles(Arrays.asList(row(null), row(null)));
        final FrameLayout first = rowView("Amina: hi");
        ForumTopicFeedTitles.spoken(titles, first, 0);
        final String general = NameRules.isolate(context.getString(R.string.forum_topic_general)) + join;
        assertEquals(general + "Amina: hi", description(first));
        ForumTopicFeedTitles.spoken(titles, first, 0);
        assertEquals(general + "Amina: hi", description(first));
        final FrameLayout second = rowView("Amina: and more");
        ForumTopicFeedTitles.spoken(titles, second, 1);
        assertEquals("Amina: and more", description(second));
        // Outside the feed, and for a row that says no sentence of its own, nothing changes.
        ForumTopicFeedTitles.spoken(null, second, 0);
        assertEquals("Amina: and more", description(second));
        final FrameLayout parts = rowView(null);
        ForumTopicFeedTitles.spoken(titles, parts, 0);
        assertNull(parts.findViewById(R.id.layout_message_container).getContentDescription());
    }

    private FrameLayout rowView(final String sentence)
    {
        final FrameLayout row = new FrameLayout(context);
        final View container = new View(context);
        container.setId(R.id.layout_message_container);
        container.setContentDescription(sentence);
        row.addView(container);
        return row;
    }

    private static String description(final View row)
    {
        return String.valueOf(row.findViewById(R.id.layout_message_container).getContentDescription());
    }
}
