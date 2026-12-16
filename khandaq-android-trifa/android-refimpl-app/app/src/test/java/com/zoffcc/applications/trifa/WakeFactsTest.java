package com.zoffcc.applications.trifa;

import android.app.Application;

import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.Message;
import com.zoffcc.applications.sorm.TRIFADatabaseGlobalsNew;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.HashMap;
import java.util.Map;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (NOT-03, docs/WAKE.md W1 and section 2): what WakeService reads of a profile, from its database as it is: per
 * contact the newest text of ours that waits, and the address book in the profile's globals.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class WakeFactsTest
{
    private static final String A = key('A');
    private static final String B = key('B');
    private static final String C = key('C');

    private InMemoryOrma db;

    private static String key(final char c)
    {
        final StringBuilder key = new StringBuilder();
        while (key.length() < 64)
        {
            key.append(c);
        }
        return key.toString();
    }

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
    public void the_newest_text_of_ours_without_its_receipt_counts_per_contact_and_nothing_else()
    {
        text(A, 1, false, 1_000L, 0, 7L);
        // A part of a long text or a caption, kept out of the wakes of the passes of before: it waits, so it counts.
        text(A, 1, false, 2_000L, TrifaToxService.PUSH_WAKE_MAX_ATTEMPTS, 8L);
        // Delivered: it waits no more.
        text(A, 1, true, 3_000L, 0, 9L);
        // Theirs.
        text(A, 0, false, 4_000L, 0, 10L);
        // A file is not W1's (WAKE.md section 3: not in this contract yet).
        final Message file = row(A, 1, false, 5_000L, 0, 11L);
        file.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        db.insertIntoMessage(file);
        // A text that could not go yet (no message id): it waits.
        text(B, 1, false, 1_500L, 0, -1L);
        // Only a delivered one.
        text(C, 1, true, 100L, 0, 12L);

        final Map<String, Long> expected = new HashMap<>();
        expected.put(A, 2_000L);
        expected.put(B, 1_500L);
        assertEquals(expected, WakeService.newestWaitingTexts());
    }

    /**
     * KHANDAQ (ANR, 16.12.2026): the waiting texts are read by index_transit_on_Message (schema 10256), whose first
     * column is "direction + 0": sorm writes it for directionInTransitEq only. With directionEq the read would walk the
     * index of TRIFA_MESSAGE_TYPE, which holds nearly every row of Message (TransitIndexTest).
     */
    @Test
    public void the_waiting_texts_are_read_by_the_index_of_those_in_transit()
    {
        text(A, 1, false, 1_000L, 0, 7L);
        db.messageReads.clear();
        WakeService.newestWaitingTexts();
        assertEquals(db.messageReads.toString(), 1, db.messageReads.size());
        final String where = db.messageReads.get(0);
        assertTrue(where, where.contains(" and direction + 0="));
        assertFalse(where, where.contains(" and direction="));
    }

    @Test
    public void the_address_book_lives_in_the_profile_s_globals_and_a_start_reads_it_again()
    {
        final WakeAddressBook book = WakeAddressBook.profileBook();
        book.addressCame(A, true, 1_000L);
        assertEquals(5_000L, book.addressAtOrFirstSeen(B, 5_000L));
        book.markDead(B);
        assertTrue(stored().contains(A + " 1000 0\n"));
        assertTrue(stored().contains(B + " 5000 1\n"));

        final WakeAddressBook again = WakeAddressBook.profileBook();
        assertEquals(1_000L, again.addressAt(A));
        assertFalse(again.isDead(A));
        assertEquals(5_000L, again.addressAt(B));
        assertTrue(again.isDead(B));

        // The same packet again within a day writes nothing; a contact removed leaves nothing.
        again.addressCame(A, false, 2_000L);
        assertEquals(1_000L, WakeAddressBook.profileBook().addressAt(A));
        again.forget(A);
        assertFalse(stored().contains(A));
        assertEquals(0L, WakeAddressBook.profileBook().addressAt(A));
    }

    private String stored()
    {
        for (final TRIFADatabaseGlobalsNew row : db.globals.all())
        {
            if (WakeAddressBook.KEY.equals(row.key))
            {
                return row.value;
            }
        }
        return "";
    }

    private void text(final String friend, final int direction, final boolean read, final long sent, final int push,
                      final long messageId)
    {
        db.insertIntoMessage(row(friend, direction, read, sent, push, messageId));
    }

    private static Message row(final String friend, final int direction, final boolean read, final long sent,
                               final int push, final long messageId)
    {
        final Message m = new Message();
        m.tox_friendpubkey = friend;
        m.direction = direction;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        m.read = read;
        m.sent_timestamp = sent;
        m.sent_push = push;
        m.message_id = messageId;
        m.text = "t" + sent;
        return m;
    }
}
