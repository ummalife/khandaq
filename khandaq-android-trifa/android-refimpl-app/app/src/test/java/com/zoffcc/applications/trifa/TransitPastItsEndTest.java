package com.zoffcc.applications.trifa;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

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
import java.util.TreeSet;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

/**
 * KHANDAQ (MSG-34, docs/AUTO-DELETE.md section 7, rule 4): our message that waits for a person who is away is in the
 * In transit tray and its counts until its end, and one that waits for a group that takes no text now is in the count
 * of the group's row. From its end on, while it is here still until the sweep takes it, the tray does not show it and
 * no count counts it, by the rule the chat, the list, search and notifications leave it out by
 * (AutoDeleteFriend.hidden, AutoDeleteGroup.hidden), on the clock the sweep goes by. A unit test has no database: the
 * rows the queries in transit read come from a stand-in here.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class TransitPastItsEndTest
{
    private static final String PERSON = "C3".repeat(32);
    private static final String GROUP = "d4".repeat(32);

    /** The rows each query in transit gives: every one gives them all, and the list keeps each row once. */
    private final List<Message> personRows = new ArrayList<>();
    private final List<GroupMessage> groupRows = new ArrayList<>();
    private AutoDeleteFriendTest.Book book;
    private OrmaDatabase before;
    private Context context;

    @Before
    public void setUp()
    {
        context = ApplicationProvider.getApplicationContext();
        book = new AutoDeleteFriendTest.Book();
        AutoDeleteFriend.useStoreForTest(book);
        before = TrifaToxService.orma;
        TrifaToxService.orma = new OrmaDatabase("", "", false)
        {
            @Override
            public Message selectFromMessage()
            {
                return new PersonRows();
            }

            @Override
            public GroupMessage selectFromGroupMessage()
            {
                return new GroupRows();
            }
        };
    }

    @After
    public void tearDown()
    {
        TrifaToxService.orma = before;
        AutoDeleteFriend.useStoreForTest(new AutoDeleteBook.DatabaseStore());
    }

    @Test
    public void our_message_to_a_person_past_its_end_is_in_no_tray_and_no_count()
    {
        final long now = System.currentTimeMillis();
        final String chat = AutoDeleteBook.personChat(PERSON);
        personRows.addAll(Arrays.asList(toPerson(1, now - 120_000L), toPerson(2, now - 60_000L),
                                        toPerson(3, now - 30_000L)));
        // 1 ended a second ago and is here until the sweep; 2 has an hour left; 3 has no end.
        book.putEnd(chat, 1, now - 1_000L, true);
        book.putEnd(chat, 2, now + 3_600_000L, true);

        assertEquals("the tray", "[2, 3]", ids(AirRepository.directTransitRows(PERSON)));
        assertEquals("the entries of the tray", 2,
                     AirRepository.directTransitMessages(context, AirRepository.directTransitRows(PERSON)).size());
        assertEquals("the count of the chat list", Integer.valueOf(2), AirRepository.directTransitCounts(context)
                .get(PERSON));

        // An end at the moment the test began has come by now as well, on the clock of the sweep.
        book.putEnd(chat, 2, now, true);
        assertEquals("[3]", ids(AirRepository.directTransitRows(PERSON)));
        assertEquals(Integer.valueOf(1), AirRepository.directTransitCounts(context).get(PERSON));

        book.putEnd(chat, 3, now - 1L, true);
        assertEquals("[]", ids(AirRepository.directTransitRows(PERSON)));
        assertNull("no count at all", AirRepository.directTransitCounts(context).get(PERSON));
    }

    @Test
    public void our_message_to_a_group_past_its_end_is_in_no_count()
    {
        final long now = System.currentTimeMillis();
        final String chat = AutoDeleteBook.groupChat(GROUP);
        groupRows.addAll(Arrays.asList(toGroup(11, now - 120_000L, HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX),
                                       toGroup(12, now - 60_000L, ""), toGroup(13, now - 30_000L, null)));
        book.putEnd(chat, 11, now - 1_000L, true);
        book.putEnd(chat, 12, now + 3_600_000L, true);

        assertEquals(Integer.valueOf(2), AirRepository.groupTransitCounts(context).get(GROUP));

        book.putEnd(chat, 12, now, true);
        book.putEnd(chat, 13, now - 1L, true);
        assertNull(AirRepository.groupTransitCounts(context).get(GROUP));
    }

    // ---- the means ----

    /** A text of ours to the person that waits for them: no receipt yet. */
    private static Message toPerson(final long id, final long sentMs)
    {
        final Message m = new Message();
        m.id = id;
        m.message_id = 100 + id;
        m.tox_friendpubkey = PERSON;
        m.direction = 1;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        m.read = false;
        m.text = "waits " + id;
        m.sent_timestamp = sentMs;
        return m;
    }

    /** A text of ours to the group that toxcore has not taken yet: no message id of its own. */
    private static GroupMessage toGroup(final long id, final long sentMs, final String messageIdTox)
    {
        final GroupMessage m = new GroupMessage();
        m.id = id;
        m.group_identifier = GROUP;
        m.direction = 1;
        m.private_message = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        m.message_id_tox = messageIdTox;
        m.text = "waits " + id;
        m.sent_timestamp = sentMs;
        return m;
    }

    private static String ids(final List<Message> rows)
    {
        final TreeSet<Long> ids = new TreeSet<>();
        for (final Message m : rows)
        {
            ids.add(m.id);
        }
        return ids.toString();
    }

    private final class PersonRows extends Message
    {
        @Override
        public List<Message> toList()
        {
            return new ArrayList<>(personRows);
        }
    }

    private final class GroupRows extends GroupMessage
    {
        @Override
        public List<GroupMessage> toList()
        {
            return new ArrayList<>(groupRows);
        }
    }
}
