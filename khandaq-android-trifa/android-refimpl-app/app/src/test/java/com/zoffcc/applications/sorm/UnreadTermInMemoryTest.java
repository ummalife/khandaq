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
 * the same count, received and sent, and the same rows received only, as the mark over the first unread of a chat
 * reads them (AirUnreadMark), and a group's for a member hidden (GroupHiddenMembers); else the list's count would
 * throw, as the newest messages' term did (NewestTermsInMemoryTest). The read mark of a chat's log, which clears the
 * flags by it, clears there what it cleared by is_newEq(true).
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
            // Received: the unread the mark over the first of them reads (AirUnreadMark).
            final List<Long> fromThem = ids(orma.selectFromMessage().tox_friendpubkeyEq(key).is_newEq(true)
                                                .directionEq(0).toList());
            assertEquals(key, key.equals(ABSENT) ? 0 : 2, fromThem.size());
            assertEquals(key, fromThem, ids(orma.selectFromMessage().tox_friendpubkeyEq(key).is_newUnread()
                                                .directionEq(0).toList()));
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
            // Received: the unread the mark over the first of them reads (AirUnreadMark), and a member's hide
            // (GroupHiddenMembers).
            final List<Long> fromOthers = ids(orma.selectFromGroupMessage().group_identifierEq(id).is_newEq(true)
                                                  .directionEq(0).toList());
            assertEquals(id, id.equals(ABSENT) ? 0 : 2, fromOthers.size());
            assertEquals(id, fromOthers, ids(orma.selectFromGroupMessage().group_identifierEq(id).is_newUnread()
                                                 .directionEq(0).toList()));
        }
        orma.selectFromGroupMessage().group_identifierEq(GROUP_IDS.get(0)).is_newUnread().toList();
        assertEquals("the read as a test sees it", "group_identifier=" + GROUP_IDS.get(0) + " and is_new=1 |  | ",
                     orma.groupMessageReads.get(orma.groupMessageReads.size() - 1));
    }

    /**
     * The read mark of a chat's log (MessageListFragment.read_front, GroupMessageListFragment.read_log) clears by the
     * term the flags of the chat's unread rows, as by is_newEq(true): those, and none of another chat.
     */
    @Test
    public void a_chats_read_mark_clears_what_the_flag_cleared()
    {
        final List<String> byFlag = readMarks(false);
        assertEquals(byFlag, readMarks(true));
        // Of each chat but the first of each table, its 4 unread of 8 stay.
        assertEquals(2 * 2 * 4, byFlag.stream().filter(row -> row.endsWith(" true")).count());
    }

    /** The flags of every row once the first chat of each table is marked read, by the term or by the flag. */
    private static List<String> readMarks(final boolean term)
    {
        final InMemoryOrma orma = new InMemoryOrma();
        for (int i = 0; i < 8; i++)
        {
            for (final String key : PERSON_KEYS)
            {
                final Message m = new Message();
                m.tox_friendpubkey = key;
                m.is_new = i % 2 == 0;
                orma.insertIntoMessage(m);
            }
            for (final String id : GROUP_IDS)
            {
                final GroupMessage m = new GroupMessage();
                m.group_identifier = id;
                m.is_new = i % 2 == 0;
                orma.insertIntoGroupMessage(m);
            }
        }
        final Message person = orma.updateMessage().tox_friendpubkeyEq(PERSON_KEYS.get(0));
        (term ? person.is_newUnread() : person.is_newEq(true)).is_new(false).execute();
        final GroupMessage group = orma.updateGroupMessage().group_identifierEq(GROUP_IDS.get(0));
        (term ? group.is_newUnread() : group.is_newEq(true)).is_new(false).execute();
        final List<String> rows = new ArrayList<>();
        for (final String key : PERSON_KEYS)
        {
            for (final Message m : orma.selectFromMessage().tox_friendpubkeyEq(key).orderByIdAsc().toList())
            {
                rows.add("p " + key + " " + m.id + " " + m.is_new);
            }
        }
        for (final String id : GROUP_IDS)
        {
            for (final GroupMessage m : orma.selectFromGroupMessage().group_identifierEq(id).orderByIdAsc().toList())
            {
                rows.add("g " + id + " " + m.id + " " + m.is_new);
            }
        }
        return rows;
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
