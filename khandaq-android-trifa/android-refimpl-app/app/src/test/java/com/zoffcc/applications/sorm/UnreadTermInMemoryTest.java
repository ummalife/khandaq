package com.zoffcc.applications.sorm;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;

/**
 * KHANDAQ (task 48, PWR-03): the chat list counts a chat's unread messages, and reads its unread albums and forwarded
 * files, by Message.is_newUnread and GroupMessage.is_newUnread (UnreadIndexTest), whose term is
 * {@code is_new + 0=1}, a number written in it. The database in memory of the unit tests and of testOldAndroid
 * (InMemoryOrma) reads it as is_newEq(true): the same rows, of every chat the rows hold and of one no row holds, and
 * the same count, received and sent; else the list's count would throw, as the newest messages' term did
 * (NewestTermsInMemoryTest).
 */
public class UnreadTermInMemoryTest
{
    /** The chats the rows hold: a person's key in upper case, a group's id in lower case, an empty one. */
    private static final List<String> PERSON_KEYS = Arrays.asList("A1B2C3D4" + "E5".repeat(28), "0F".repeat(32), "");
    private static final List<String> GROUP_IDS = Arrays.asList("a1b2c3d4" + "e5".repeat(28), "0f".repeat(32), "");
    /** And one no row holds. */
    private static final String ABSENT = "ab".repeat(32);

    @Test
    public void a_persons_unread_are_those_of_the_flag()
    {
        final InMemoryOrma orma = new InMemoryOrma();
        for (final String key : PERSON_KEYS)
        {
            for (int i = 0; i < 8; i++)
            {
                final Message m = new Message();
                m.tox_friendpubkey = key;
                m.is_new = i % 2 == 0;
                m.direction = i % 4 < 2 ? 0 : 1;
                orma.insertIntoMessage(m);
            }
        }
        for (final String key : withAbsent(PERSON_KEYS))
        {
            final List<Long> plain = ids(orma.selectFromMessage().tox_friendpubkeyEq(key).is_newEq(true).toList());
            assertEquals(key, key.equals(ABSENT) ? 0 : 4, plain.size());
            assertEquals(key, plain, ids(orma.selectFromMessage().tox_friendpubkeyEq(key).is_newUnread().toList()));
            assertEquals(key, plain.size(), orma.selectFromMessage().tox_friendpubkeyEq(key).is_newUnread().count());
        }
    }

    @Test
    public void a_groups_unread_are_those_of_the_flag()
    {
        final InMemoryOrma orma = new InMemoryOrma();
        for (final String id : GROUP_IDS)
        {
            for (int i = 0; i < 8; i++)
            {
                final GroupMessage m = new GroupMessage();
                m.group_identifier = id;
                m.is_new = i % 2 == 0;
                m.direction = i % 4 < 2 ? 0 : 1;
                orma.insertIntoGroupMessage(m);
            }
        }
        for (final String id : withAbsent(GROUP_IDS))
        {
            final List<Long> plain = ids(orma.selectFromGroupMessage().group_identifierEq(id).is_newEq(true).toList());
            assertEquals(id, id.equals(ABSENT) ? 0 : 4, plain.size());
            assertEquals(id, plain,
                         ids(orma.selectFromGroupMessage().group_identifierEq(id).is_newUnread().toList()));
            assertEquals(id, plain.size(),
                         orma.selectFromGroupMessage().group_identifierEq(id).is_newUnread().count());
        }
        orma.selectFromGroupMessage().group_identifierEq(GROUP_IDS.get(0)).is_newUnread().toList();
        assertEquals("the read as a test sees it", "group_identifier=" + GROUP_IDS.get(0) + " and is_new=1 |  | ",
                     orma.groupMessageReads.get(orma.groupMessageReads.size() - 1));
    }

    private static List<String> withAbsent(final List<String> ids)
    {
        final List<String> out = new ArrayList<>(ids);
        out.add(ABSENT);
        return out;
    }

    private static List<Long> ids(final List<?> rows)
    {
        final List<Long> out = new ArrayList<>();
        for (final Object row : rows)
        {
            out.add(row instanceof Message ? ((Message) row).id : ((GroupMessage) row).id);
        }
        return out;
    }
}
