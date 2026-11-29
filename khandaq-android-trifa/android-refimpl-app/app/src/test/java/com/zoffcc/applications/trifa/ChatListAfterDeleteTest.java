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
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

/**
 * KHANDAQ (inbox #61): once a message is deleted, here (for me or for everyone) or by the person or member who wrote
 * it, its chat's row in the list is built again from the messages left: the newest of them gives the words, the time
 * and the place in the list, and the unread count is counted again. A member's delete told the list nothing, so the
 * row kept the deleted message's words and time; and a group's newest message and every unread count are kept for a
 * second, so a build within that second still found the deleted message, as did a read the delete overtook. A unit
 * test has no database: the rows the list reads come from a stand-in here.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ChatListAfterDeleteTest
{
    /** Two messages 26 minutes apart; the later one is deleted. */
    private static final long EARLIER_MS = 1_795_000_000_000L;
    private static final long DELETED_MS = EARLIER_MS + 26 * 60_000L;
    /** The caches are static: every test has chats of its own. */
    private static final AtomicInteger CHATS = new AtomicInteger();

    /** The group's rows in the stand-in database, in no order: the list picks the newest. */
    private final List<GroupMessage> groupRows = new ArrayList<>();
    private int groupUnread = 0;
    private int friendUnread = 0;
    /** Runs while the next read of the group's rows is under way, after the rows were read. */
    private Runnable duringNextGroupRead = null;
    /** Runs while the next count of unread messages is under way, after they were counted. */
    private Runnable duringNextCount = null;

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
        };
    }

    @After
    public void tearDown()
    {
        TrifaToxService.orma = null;
        AirRepository.chatWatcher = null;
    }

    @Test
    public void after_a_delete_the_group_row_has_the_message_left_not_the_one_kept_for_a_second()
    {
        final String group = nextChat();
        final GroupMessage earlier = groupMessage("earlier", EARLIER_MS);
        final GroupMessage deleted = groupMessage("deleted", DELETED_MS);
        groupRows.addAll(Arrays.asList(earlier, deleted));
        assertSame(deleted, ChatListUiHelper.group_last_message(group));

        groupRows.remove(deleted);
        AirRepository.onGroupMessageDeleted(group);

        assertSame(earlier, ChatListUiHelper.group_last_message(group));
        assertEquals(EARLIER_MS, ChatListUiHelper.group_last_message_timestamp_ms(group));
    }

    @Test
    public void a_read_the_delete_overtook_does_not_keep_the_deleted_message()
    {
        final String group = nextChat();
        final GroupMessage earlier = groupMessage("earlier", EARLIER_MS);
        final GroupMessage deleted = groupMessage("deleted", DELETED_MS);
        groupRows.addAll(Arrays.asList(earlier, deleted));
        // The member's delete lands while a build reads the group: that read still holds what it found.
        duringNextGroupRead = () -> {
            groupRows.remove(deleted);
            AirRepository.onGroupMessageDeleted(group);
        };
        assertSame(deleted, ChatListUiHelper.group_last_message(group));
        // The build the delete asked for reads the group again.
        assertSame(earlier, ChatListUiHelper.group_last_message(group));
    }

    @Test
    public void a_deleted_unread_message_leaves_the_unread_count()
    {
        final String group = nextChat();
        groupUnread = 1;
        assertEquals(1, ChatListUiHelper.cached_group_unread_count(group));
        groupUnread = 0;
        AirRepository.onGroupMessageDeleted(group);
        assertEquals(0, ChatListUiHelper.cached_group_unread_count(group));

        final String person = nextChat().toUpperCase(Locale.ROOT);
        friendUnread = 1;
        assertEquals(1, ChatListUiHelper.cached_friend_unread_count(person));
        friendUnread = 0;
        AirRepository.onFriendMessageDeleted(person);
        assertEquals(0, ChatListUiHelper.cached_friend_unread_count(person));
    }

    @Test
    public void a_count_the_delete_overtook_does_not_keep_the_deleted_message()
    {
        final String group = nextChat();
        groupUnread = 1;
        // The delete lands while a build counts the chat's unread messages: that count still includes it.
        duringNextCount = () -> {
            groupUnread = 0;
            AirRepository.onGroupMessageDeleted(group);
        };
        assertEquals(1, ChatListUiHelper.cached_group_unread_count(group));
        // The build the delete asked for counts again.
        assertEquals(0, ChatListUiHelper.cached_group_unread_count(group));

        final String person = nextChat().toUpperCase(Locale.ROOT);
        friendUnread = 1;
        duringNextCount = () -> {
            friendUnread = 0;
            AirRepository.onFriendMessageDeleted(person);
        };
        assertEquals(1, ChatListUiHelper.cached_friend_unread_count(person));
        assertEquals(0, ChatListUiHelper.cached_friend_unread_count(person));
    }

    @Test
    public void the_list_is_asked_to_build_its_rows_again()
    {
        final AtomicInteger asked = new AtomicInteger();
        AirRepository.chatWatcher = () -> asked.incrementAndGet();
        AirRepository.onFriendMessageDeleted(nextChat().toUpperCase(Locale.ROOT));
        AirRepository.onGroupMessageDeleted(nextChat());
        assertEquals(2, asked.get());
    }

    private static String nextChat()
    {
        return String.format(Locale.ROOT, "%064x", 0x61000 + CHATS.incrementAndGet());
    }

    private static GroupMessage groupMessage(final String text, final long timeMs)
    {
        final GroupMessage m = new GroupMessage();
        m.text = text;
        m.sent_timestamp = timeMs;
        m.rcvd_timestamp = timeMs;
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
            final List<GroupMessage> rows = new ArrayList<>(groupRows);
            final Runnable during = duringNextGroupRead;
            duringNextGroupRead = null;
            if (during != null)
            {
                during.run();
            }
            return rows;
        }

        @Override
        public int count()
        {
            final int counted = groupUnread;
            runDuringNextCount();
            return counted;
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
            final int counted = friendUnread;
            runDuringNextCount();
            return counted;
        }
    }

    private void runDuringNextCount()
    {
        final Runnable during = duringNextCount;
        duringNextCount = null;
        if (during != null)
        {
            during.run();
        }
    }
}
