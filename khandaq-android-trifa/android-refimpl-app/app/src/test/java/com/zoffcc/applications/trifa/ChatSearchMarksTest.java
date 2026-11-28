package com.zoffcc.applications.trifa;

import android.content.Context;

import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ApplicationProvider;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.List;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

/**
 * KHANDAQ (search highlight, 29.11): the rows of a chat mark their match of its search query as they bind, and the
 * list skips its rebuild when the messages it gets are the ones it shows (so that media do not blink on each refresh).
 * A query that found the same messages as the one before ("bet", then "beta") left the earlier one marked, and a
 * search closed after it had found every message left its marks on. The rows are drawn again for each new query, and
 * only for one.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ChatSearchMarksTest
{
    private static final String PERSON = "B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2BBBB0002";
    private static final String PEER = "C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3CCCC0003";
    private static final long T = 1_795_870_000_000L;

    private Context context;
    private String directSearch;
    private String groupSearch;

    @Before
    public void noQueryOn()
    {
        context = ApplicationProvider.getApplicationContext();
        directSearch = MessageListFragment.search_messages_text;
        groupSearch = GroupMessageListFragment.group_search_messages_text;
        MessageListFragment.search_messages_text = null;
        GroupMessageListFragment.group_search_messages_text = null;
    }

    @After
    public void theAppsQueriesBack()
    {
        MessageListFragment.search_messages_text = directSearch;
        GroupMessageListFragment.group_search_messages_text = groupSearch;
    }

    @Test
    public void a_chat_with_one_person_draws_its_rows_again_for_a_query_that_finds_the_same_messages()
    {
        final MessagelistAdapter chat = new MessagelistAdapter(context, new ArrayList<>());
        final int[] drawn = drawings(chat);

        MessageListFragment.search_messages_text = "bet";
        chat.add_list_clear(directLog("Q86 reply beta"));
        assertEquals(1, drawn[0]);

        MessageListFragment.search_messages_text = "beta";
        chat.add_list_clear(directLog("Q86 reply beta"));
        assertEquals("the rows mark beta, not bet", 2, drawn[0]);
    }

    @Test
    public void a_chat_with_one_person_shown_again_for_the_same_query_is_not_drawn_again()
    {
        final MessagelistAdapter chat = new MessagelistAdapter(context, new ArrayList<>());
        final int[] drawn = drawings(chat);

        MessageListFragment.search_messages_text = "beta";
        chat.add_list_clear(directLog("Q86 reply beta"));
        chat.add_list_clear(directLog("Q86 reply beta"));
        assertEquals("a refresh under the same query keeps the rows as they are", 1, drawn[0]);

        MessageListFragment.search_messages_text = null;
        chat.add_list_clear(directLog("Q86 base alpha", "Q86 reply beta"));
        chat.add_list_clear(directLog("Q86 base alpha", "Q86 reply beta"));
        assertEquals("and so does a refresh with no query on", 2, drawn[0]);
    }

    @Test
    public void a_chat_with_one_person_loses_its_marks_when_a_search_that_found_every_message_closes()
    {
        final MessagelistAdapter chat = new MessagelistAdapter(context, new ArrayList<>());
        final int[] drawn = drawings(chat);

        MessageListFragment.search_messages_text = "Q86";
        chat.add_list_clear(directLog("Q86 base alpha", "Q86 reply beta"));
        assertEquals(1, drawn[0]);

        MessageListFragment.search_messages_text = null;
        chat.add_list_clear(directLog("Q86 base alpha", "Q86 reply beta"));
        assertEquals("the rows are drawn with no marks", 2, drawn[0]);
    }

    @Test
    public void an_empty_query_marks_nothing_as_no_query_does()
    {
        assertNull(MessagelistAdapter.marked_query(null));
        assertNull(MessagelistAdapter.marked_query(""));
        assertEquals("be", MessagelistAdapter.marked_query("be"));

        final MessagelistAdapter chat = new MessagelistAdapter(context, new ArrayList<>());
        final int[] drawn = drawings(chat);
        chat.add_list_clear(directLog("Q86 base alpha"));
        MessageListFragment.search_messages_text = "";
        chat.add_list_clear(directLog("Q86 base alpha"));
        assertEquals("an emptied field draws nothing anew", 1, drawn[0]);
    }

    @Test
    public void a_chat_opened_under_a_query_is_drawn_again_only_when_the_query_changes()
    {
        MessageListFragment.search_messages_text = "beta";
        final MessagelistAdapter chat = new MessagelistAdapter(context, directLog("Q86 reply beta"));
        final int[] drawn = drawings(chat);

        chat.add_list_clear(directLog("Q86 reply beta"));
        assertEquals("its rows bind with beta as they come", 0, drawn[0]);

        MessageListFragment.search_messages_text = "reply beta";
        chat.add_list_clear(directLog("Q86 reply beta"));
        assertEquals(1, drawn[0]);
    }

    @Test
    public void a_group_draws_its_rows_again_for_each_new_query_and_only_for_one()
    {
        final GroupMessagelistAdapter group = new GroupMessagelistAdapter(context, new ArrayList<>());
        final int[] drawn = drawings(group);

        GroupMessageListFragment.group_search_messages_text = "bet";
        group.add_list_clear(groupLog("Q86 reply beta"));
        assertEquals(1, drawn[0]);

        GroupMessageListFragment.group_search_messages_text = "beta";
        group.add_list_clear(groupLog("Q86 reply beta"));
        assertEquals("the rows mark beta, not bet", 2, drawn[0]);

        group.add_list_clear(groupLog("Q86 reply beta"));
        assertEquals("a refresh under the same query keeps the rows as they are", 2, drawn[0]);

        // The search had found every message of the group: closing it takes the marks away.
        GroupMessageListFragment.group_search_messages_text = null;
        group.add_list_clear(groupLog("Q86 reply beta"));
        assertEquals(3, drawn[0]);
    }

    /** Counts the list's full redraws (notifyDataSetChanged). */
    private static int[] drawings(final RecyclerView.Adapter<?> adapter)
    {
        final int[] count = {0};
        adapter.registerAdapterDataObserver(new RecyclerView.AdapterDataObserver()
        {
            @Override
            public void onChanged()
            {
                count[0]++;
            }
        });
        return count;
    }

    /** A log as the database gives it: new messages each time, with the same content. */
    private static List<Message> directLog(final String... texts)
    {
        final List<Message> log = new ArrayList<>();
        for (int i = 0; i < texts.length; i++)
        {
            final Message m = new Message();
            m.id = i + 1;
            m.direction = 1;
            m.tox_friendpubkey = PERSON;
            m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
            m.sent_timestamp = T + i * 60_000L;
            m.rcvd_timestamp = m.sent_timestamp + 400;
            m.text = texts[i];
            log.add(m);
        }
        return log;
    }

    private static List<GroupMessage> groupLog(final String... texts)
    {
        final List<GroupMessage> log = new ArrayList<>();
        for (int i = 0; i < texts.length; i++)
        {
            final GroupMessage m = new GroupMessage();
            m.id = i + 1;
            m.direction = 0;
            m.tox_group_peer_pubkey = PEER;
            m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
            m.sent_timestamp = T + i * 60_000L;
            m.rcvd_timestamp = m.sent_timestamp + 600;
            m.text = texts[i];
            log.add(m);
        }
        return log;
    }
}
