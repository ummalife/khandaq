package com.zoffcc.applications.sorm;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import static com.zoffcc.applications.sorm.OrmaDatabase.BINDVAR_OFFSET_WHERE;
import static com.zoffcc.applications.sorm.OrmaDatabase.BINDVAR_TYPE_String;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (testOldAndroid, 23.12.2026): the chat list reads the newest messages of a chat by
 * Message.tox_friendpubkeyNewestEq and GroupMessage.group_identifierNewestEq (task 48, NewestIndexTest), whose first
 * term is {@code substr(column, 1, 8)=substr(?N, 1, 8)}. The database in memory of the unit tests and of
 * testOldAndroid (InMemoryOrma) read no such term and threw; Air's list caught that at each refresh (AirRepository),
 * and the main screen of testOldAndroid stayed empty on every version of Android ("never held the two chats in the
 * list"). Here these reads give the rows of the plain term, in its order, for every id the rows hold, for one that
 * begins as another and for one no row holds; the first term alone takes the first 8 characters of a text, as SQLite
 * does; and a term written otherwise is still not read.
 */
public class NewestTermsInMemoryTest
{
    // A person's key is its upper case; another person's may begin with the same 8 characters.
    private static final String PERSON = "A1B2C3D4" + "E5".repeat(28);
    private static final String PERSON_ALIKE = "A1B2C3D4" + "F6".repeat(28);
    // A group's id is its lower case; another group's may begin with the same 8 characters.
    private static final String GROUP = "a1b2c3d4" + "e5".repeat(28);
    private static final String GROUP_ALIKE = "a1b2c3d4" + "f6".repeat(28);
    private static final String OTHER = "0f".repeat(32);
    private static final String SHORT = "a1b2";
    /** The ids the rows hold, as the app writes them and not: case, one alike, a short one, an empty one, NULL. */
    private static final List<String> PERSON_KEYS = Arrays.asList(PERSON, PERSON.toLowerCase(Locale.ROOT),
                                                                  PERSON_ALIKE, OTHER.toUpperCase(Locale.ROOT),
                                                                  SHORT.toUpperCase(Locale.ROOT), "", null);
    private static final List<String> GROUP_IDS = Arrays.asList(GROUP, GROUP.toUpperCase(Locale.ROOT), GROUP_ALIKE,
                                                                OTHER, SHORT, "", "-1", null);
    /** And one no row holds. */
    private static final String ABSENT = "ab".repeat(32);
    private static final int ROWS_OF_A_CHAT = 4;
    /** The first term of tox_friendpubkeyNewestEq and of group_identifierNewestEq, as sorm writes them. */
    private static final String FIRST_8_OF_KEY = "substr(tox_friendpubkey, 1, 8)=substr(?N, 1, 8)";
    private static final String FIRST_8_OF_GROUP = "substr(group_identifier, 1, 8)=substr(?N, 1, 8)";

    @Test
    public void a_persons_newest_messages_are_those_of_the_plain_term()
    {
        final InMemoryOrma orma = new InMemoryOrma();
        int number = 0;
        for (final String key : PERSON_KEYS)
        {
            for (int i = 0; i < ROWS_OF_A_CHAT; i++)
            {
                number++;
                final Message m = new Message();
                m.tox_friendpubkey = key;
                // The order of receipt is not the order of sending.
                m.rcvd_timestamp = 1_000L * number;
                m.sent_timestamp = 1_000L * (ROWS_OF_A_CHAT * PERSON_KEYS.size() - number);
                orma.insertIntoMessage(m);
            }
        }
        for (final String key : withAbsent(PERSON_KEYS))
        {
            for (final int limit : new int[]{1, 100})
            {
                final List<Long> plain = ids(orma.selectFromMessage().tox_friendpubkeyEq(key)
                                                 .orderByRcvd_timestampDesc().limit(limit).toList());
                assertEquals(key + ": its rows", key.equals(ABSENT) ? 0 : Math.min(limit, ROWS_OF_A_CHAT),
                             plain.size());
                assertEquals(key + ", by receipt, limit " + limit, plain,
                             ids(orma.selectFromMessage().tox_friendpubkeyNewestEq(key).orderByRcvd_timestampDesc()
                                     .limit(limit).toList()));
                assertEquals(key + ", by sending, limit " + limit,
                             ids(orma.selectFromMessage().tox_friendpubkeyEq(key).orderBySent_timestampDesc()
                                     .limit(limit).toList()),
                             ids(orma.selectFromMessage().tox_friendpubkeyNewestEq(key).orderBySent_timestampDesc()
                                     .limit(limit).toList()));
            }
        }
        assertEquals("the rows of the person, newest first", Arrays.asList(4L, 3L, 2L, 1L),
                     ids(orma.selectFromMessage().tox_friendpubkeyNewestEq(PERSON).orderByRcvd_timestampDesc()
                             .limit(100).toList()));

        // The first term alone: the first 8 characters, in their case; a shorter id whole; NULL none.
        assertEquals(Arrays.asList(1L, 2L, 3L, 4L, 9L, 10L, 11L, 12L),
                     ids(withTerm(orma.selectFromMessage(), FIRST_8_OF_KEY, PERSON).toList()));
        assertEquals(Arrays.asList(17L, 18L, 19L, 20L),
                     ids(withTerm(orma.selectFromMessage(), FIRST_8_OF_KEY, SHORT.toUpperCase(Locale.ROOT)).toList()));
        assertEquals(Arrays.asList(21L, 22L, 23L, 24L),
                     ids(withTerm(orma.selectFromMessage(), FIRST_8_OF_KEY, "").toList()));
    }

    @Test
    public void a_groups_newest_messages_are_those_of_the_plain_term()
    {
        final InMemoryOrma orma = new InMemoryOrma();
        int number = 0;
        for (final String id : GROUP_IDS)
        {
            for (int i = 0; i < ROWS_OF_A_CHAT; i++)
            {
                number++;
                final GroupMessage m = new GroupMessage();
                m.group_identifier = id;
                m.rcvd_timestamp = 1_000L * number;
                m.sent_timestamp = 1_000L * (ROWS_OF_A_CHAT * GROUP_IDS.size() - number);
                orma.insertIntoGroupMessage(m);
            }
        }
        for (final String id : withAbsent(GROUP_IDS))
        {
            // The two reads of the chat list: its first 20, and the run behind members hidden here.
            for (final int limit : new int[]{20, 1000})
            {
                final List<Long> plain = ids(orma.selectFromGroupMessage().group_identifierEq(id)
                                                 .orderByRcvd_timestampDesc().limit(limit).toList());
                assertEquals(id + ": its rows", id.equals(ABSENT) ? 0 : ROWS_OF_A_CHAT, plain.size());
                assertEquals(id + ", limit " + limit, plain,
                             ids(orma.selectFromGroupMessage().group_identifierNewestEq(id)
                                     .orderByRcvd_timestampDesc().limit(limit).toList()));
            }
        }
        assertEquals("the rows of the group, newest first", Arrays.asList(4L, 3L, 2L, 1L),
                     ids(orma.selectFromGroupMessage().group_identifierNewestEq(GROUP).orderByRcvd_timestampDesc()
                             .limit(20).toList()));
        assertEquals("the read as a test sees it",
                     "substr(group_identifier, 1, 8)=a1b2c3d4 and group_identifier=" + GROUP
                     + " | order by rcvd_timestamp DESC | limit 20",
                     orma.groupMessageReads.get(orma.groupMessageReads.size() - 1));

        assertEquals(Arrays.asList(1L, 2L, 3L, 4L, 9L, 10L, 11L, 12L),
                     ids(withTerm(orma.selectFromGroupMessage(), FIRST_8_OF_GROUP, GROUP).toList()));
        assertEquals(Arrays.asList(17L, 18L, 19L, 20L),
                     ids(withTerm(orma.selectFromGroupMessage(), FIRST_8_OF_GROUP, SHORT).toList()));
    }

    /**
     * SQLite counts the characters of a text, not its bytes nor Java's UTF-16 units: four accented letters (two bytes
     * each), an emoji (four bytes, two units) and three letters more are 8 characters.
     */
    @Test
    public void the_first_term_takes_characters_as_sqlite_does()
    {
        final String letters = "\u00e9\u00e8\u00ea\u00eb";
        final String wide = letters + "\uD83D\uDE00";
        final String key = wide + "abc-1";
        final InMemoryOrma orma = new InMemoryOrma();
        for (final String k : new String[]{key, wide + "abc-2", wide + "abX-3", letters + "ZZZZ-4"})
        {
            final Message m = new Message();
            m.tox_friendpubkey = k;
            orma.insertIntoMessage(m);
        }
        // The 8th character differs in row 3; its first 8 UTF-16 units do not, nor the first 8 bytes of row 4.
        assertEquals(Arrays.asList(1L, 2L), ids(withTerm(orma.selectFromMessage(), FIRST_8_OF_KEY, key).toList()));
        assertEquals(Collections.singletonList(1L),
                     ids(orma.selectFromMessage().tox_friendpubkeyNewestEq(key).toList()));
    }

    /** The term from another character than the first, or of two lengths, is no term sorm writes: it fails a test. */
    @Test
    public void a_term_written_otherwise_is_not_read()
    {
        final InMemoryOrma orma = new InMemoryOrma();
        final Message m = new Message();
        m.tox_friendpubkey = PERSON;
        orma.insertIntoMessage(m);
        assertEquals(1, withTerm(orma.selectFromMessage(), FIRST_8_OF_KEY, PERSON).toList().size());
        for (final String term : new String[]{"substr(tox_friendpubkey, 2, 8)=substr(?N, 2, 8)",
                                              "substr(tox_friendpubkey, 1, 8)=substr(?N, 1, 9)",
                                              "substr(tox_friendpubkey, 1, 0)=substr(?N, 1, 0)",
                                              "substr(tox_friendpubkey, 1, 8)=?N"})
        {
            try
            {
                withTerm(orma.selectFromMessage(), term, PERSON).toList();
                fail("read: " + term);
            }
            catch (AssertionError e)
            {
                assertTrue(term + ": " + e.getMessage(),
                           e.getMessage().startsWith("a where term this does not read: substr(tox_friendpubkey"));
            }
        }
    }

    /** The query with {@code term} alone, its ?N bound to {@code value} as sorm binds a text. */
    private static Message withTerm(final Message query, final String term, final String value)
    {
        query.sql_where = query.sql_where + " and " + term.replace("?N", "?" + (BINDVAR_OFFSET_WHERE
                                                                                  + query.bind_where_count)) + " ";
        query.bind_where_vars.add(new OrmaDatabase.OrmaBindvar(BINDVAR_TYPE_String, value));
        query.bind_where_count++;
        return query;
    }

    private static GroupMessage withTerm(final GroupMessage query, final String term, final String value)
    {
        query.sql_where = query.sql_where + " and " + term.replace("?N", "?" + (BINDVAR_OFFSET_WHERE
                                                                                  + query.bind_where_count)) + " ";
        query.bind_where_vars.add(new OrmaDatabase.OrmaBindvar(BINDVAR_TYPE_String, value));
        query.bind_where_count++;
        return query;
    }

    private static List<String> withAbsent(final List<String> ids)
    {
        final List<String> out = new ArrayList<>();
        for (final String id : ids)
        {
            if (id != null)
            {
                out.add(id);
            }
        }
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
