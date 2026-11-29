package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox #61): a chat's row follows a message that comes in within a second of the one before. A group's
 * newest message and every unread count are kept for a second, and a message that came in only asked the list to
 * build again: a second message within that second left a group's row on the first one, and a row's unread count one
 * short, until the next build (the 30 s peer sync, the 60 s tick). Through the paths a message takes: a group's row
 * hears of it through FriendListFragment.refresh_group_chat_list_row, a person's message is stored by
 * HelperMessage.insert_into_message_db. A unit test has no database: the rows the list reads come from a stand-in.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ChatListNewMessageTest
{
    /** Two messages 400 ms apart, well within the second the list keeps what it read. */
    private static final long FIRST_MS = 1_795_000_000_000L;
    private static final long SECOND_MS = FIRST_MS + 400L;
    /** The caches are static: every test has chats of its own. */
    private static final AtomicInteger CHATS = new AtomicInteger();

    /** The group's rows in the stand-in database, in no order: the list picks the newest. */
    private final List<GroupMessage> groupRows = new ArrayList<>();
    private int groupUnread = 0;
    private int friendUnread = 0;
    private int stored = 0;

    @Before
    public void setUp()
    {
        TrifaToxService.orma = new OrmaDatabase("", "", false)
        {
            @Override
            public GroupMessage selectFromGroupMessage()
            {
                return new GroupRows();
            }

            @Override
            public Message selectFromMessage()
            {
                return new FriendRows();
            }

            @Override
            public long insertIntoMessage(final Message obj)
            {
                stored++;
                return 1000L + stored;
            }
        };
    }

    @After
    public void tearDown()
    {
        TrifaToxService.orma = null;
    }

    @Test
    public void a_group_message_within_the_second_is_the_one_its_row_shows()
    {
        final String group = nextChat();
        final GroupMessage first = groupMessage("first", FIRST_MS);
        groupRows.add(first);
        groupUnread = 1;
        // The row is built for the first message and keeps what it read for a second.
        assertSame(first, ChatListUiHelper.group_last_message(group));
        assertEquals(1, ChatListUiHelper.cached_group_unread_count(group));

        final GroupMessage second = groupMessage("second", SECOND_MS);
        groupRows.add(second);
        groupUnread = 2;
        new FriendListFragment().refresh_group_chat_list_row(group);

        assertSame(second, ChatListUiHelper.group_last_message(group));
        assertEquals(SECOND_MS, ChatListUiHelper.group_last_message_timestamp_ms(group));
        assertEquals(2, ChatListUiHelper.cached_group_unread_count(group));
    }

    @Test
    public void a_message_from_a_person_within_the_second_is_counted_unread()
    {
        final String person = nextChat().toUpperCase(Locale.ROOT);
        friendUnread = 1;
        assertEquals(1, ChatListUiHelper.cached_friend_unread_count(person));

        friendUnread = 2;
        assertTrue(HelperMessage.insert_into_message_db(incoming(person, SECOND_MS), false) > 0);

        assertEquals(1, stored);
        assertEquals(2, ChatListUiHelper.cached_friend_unread_count(person));
    }

    private static String nextChat()
    {
        return String.format(Locale.ROOT, "%064x", 0x62000 + CHATS.incrementAndGet());
    }

    private static GroupMessage groupMessage(final String text, final long timeMs)
    {
        final GroupMessage m = new GroupMessage();
        m.text = text;
        m.sent_timestamp = timeMs;
        m.rcvd_timestamp = timeMs;
        return m;
    }

    private static Message incoming(final String person, final long timeMs)
    {
        final Message m = new Message();
        m.tox_friendpubkey = person;
        m.direction = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.text = "second";
        m.sent_timestamp = timeMs;
        m.rcvd_timestamp = timeMs;
        m.is_new = true;
        return m;
    }

    /** The group's rows as the list asks for them: by group, newest received first, at most 20; or how many are new. */
    private final class GroupRows extends GroupMessage
    {
        @Override
        public GroupMessage group_identifierEq(final String group_identifier)
        {
            return this;
        }

        @Override
        public GroupMessage orderByRcvd_timestampDesc()
        {
            return this;
        }

        @Override
        public GroupMessage limit(final int rowcount)
        {
            return this;
        }

        @Override
        public GroupMessage is_newEq(final boolean is_new)
        {
            return this;
        }

        @Override
        public List<GroupMessage> toList()
        {
            return new ArrayList<>(groupRows);
        }

        @Override
        public int count()
        {
            return groupUnread;
        }
    }

    /** A person's rows, only as the unread count asks for them. */
    private final class FriendRows extends Message
    {
        @Override
        public Message tox_friendpubkeyEq(final String tox_friendpubkey)
        {
            return this;
        }

        @Override
        public Message is_newEq(final boolean is_new)
        {
            return this;
        }

        @Override
        public int count()
        {
            return friendUnread;
        }
    }
}
