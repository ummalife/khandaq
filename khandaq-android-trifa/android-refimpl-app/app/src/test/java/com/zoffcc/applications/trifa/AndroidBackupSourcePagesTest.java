package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;

/**
 * KHANDAQ (PRF-02, docs/PROFILE-BACKUP.md 10.1): a backup reads each chat a page of rows at a time, so a long history is
 * never held whole; every line still comes once and in its order, across the edges of the pages and when the last page
 * is full.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AndroidBackupSourcePagesTest
{
    private static final String PERSON = "5F5A8619F6759771D68BF8DDB53C0A9799CD863A723AABA9C7B877E371EB4036";
    private static final String GROUP = "882321a41fa5250e0d46c3157372b41efb6b460c8d311e481cc357f8552f1dc2";
    private static final String MEMBER = "B2F10AF75048AECFB6072DCB2C6A2F44A60F7B883EC06417DD317834040C17A3";
    private InMemoryOrma db;

    @Before
    public void setUp()
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
    }

    @After
    public void tearDown()
    {
        TrifaToxService.orma = null;
    }

    @Test
    public void a_chat_longer_than_a_page_comes_whole_and_in_its_order() throws IOException
    {
        final FriendList friend = new FriendList();
        friend.tox_public_key_string = PERSON;
        db.insertIntoFriendList(friend);
        final int count = 2 * AndroidBackupSource.PAGE + 3;
        for (int i = 0; i < count; i++)
        {
            final Message m = new Message();
            m.tox_friendpubkey = PERSON;
            m.direction = 0;
            m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
            m.text = "line " + i;
            // Inserted against the order of their time: the time decides.
            m.sent_timestamp = 1_000_000L + count - i;
            db.insertIntoMessage(m);
        }
        final List<Map<String, Object>> lines = lines("person");
        assertEquals(count, lines.size());
        for (int k = 0; k < count; k++)
        {
            assertEquals("line " + (count - 1 - k), lines.get(k).get("text"));
        }
    }

    @Test
    public void a_group_of_exactly_a_page_ends_at_the_empty_page_after_it() throws IOException
    {
        final GroupDB group = new GroupDB();
        group.group_identifier = GROUP;
        group.name = "Study circle";
        db.insertIntoGroupDB(group);
        for (int i = 0; i < AndroidBackupSource.PAGE; i++)
        {
            final GroupMessage m = new GroupMessage();
            m.group_identifier = GROUP;
            m.tox_group_peer_pubkey = MEMBER;
            m.direction = 0;
            m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
            m.text = "word " + i;
            m.message_id_tox = "";
            m.sent_timestamp = 2_000_000L + i;
            db.insertIntoGroupMessage(m);
        }
        final List<Map<String, Object>> lines = lines("group");
        assertEquals(AndroidBackupSource.PAGE, lines.size());
        for (int i = 0; i < lines.size(); i++)
        {
            assertEquals("word " + i, lines.get(i).get("text"));
        }
    }

    private static List<Map<String, Object>> lines(final String kind) throws IOException
    {
        final List<Map<String, Object>> out = new ArrayList<>();
        for (final BackupExport.Chat chat : new AndroidBackupSource(RuntimeEnvironment.getApplication()).chats())
        {
            if (kind.equals(kindOf(chat)))
            {
                chat.lines(line -> out.add(line.line));
            }
        }
        return out;
    }

    private static String kindOf(final BackupExport.Chat chat)
    {
        final String name = chat.getClass().getSimpleName();
        return "Person".equals(name) ? "person" : "Group".equals(name) ? "group" : "saved";
    }
}
