package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 31, docs/AUTO-DELETE.md): auto-delete in a chat with a person on Android (AutoDeleteFriend) over a
 * book of the test's own: a timer that comes is taken, kept and answered, and the same again is no news; our change
 * is kept until the contact sends it back; the end of a message of theirs, of ours and of one without an end; a
 * message of theirs that came after its end is not stored; ends that wait for their message are bounded; Saved
 * Messages has no timer.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AutoDeleteFriendTest
{
    private static final String THEM = "5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A";
    private static final String US_LOWER = "1111111111111111111111111111111111111111111111111111111111111111";
    private static final long NOW = 1_797_156_000_000L;

    /** The book, in memory. */
    static class Book implements AutoDeleteBook.Store
    {
        final Map<String, String> timers = new HashMap<>();
        final Map<String, long[]> ends = new HashMap<>();

        @Override
        public String timer(final String chat)
        {
            return timers.get(chat);
        }

        @Override
        public void putTimer(final String chat, final String line)
        {
            timers.put(chat, line);
        }

        @Override
        public void putEnd(final String chat, final long messageId, final long expiresMs, final boolean firstHand)
        {
            ends.put(chat + "#" + messageId, new long[]{expiresMs, firstHand ? 1 : 0});
        }

        @Override
        public void dropEnd(final String chat, final long messageId)
        {
            ends.remove(chat + "#" + messageId);
        }

        @Override
        public long[] end(final String chat, final long messageId)
        {
            return ends.get(chat + "#" + messageId);
        }

        @Override
        public List<AutoDeleteBook.Due> due(final long nowMs, final int most)
        {
            return new ArrayList<>();
        }

        @Override
        public long nearest()
        {
            return 0L;
        }

        @Override
        public void prune()
        {
        }

        @Override
        public boolean ended(final String chat, final long messageId, final long nowMs)
        {
            final long[] e = ends.get(chat + "#" + messageId);
            return e != null && e[0] <= nowMs;
        }

        @Override
        public int endedUnread(final String chat, final String pubkey, final long nowMs)
        {
            int n = 0;
            for (final Map.Entry<String, long[]> e : ends.entrySet())
            {
                if (e.getKey().startsWith(chat + "#") && e.getValue()[0] <= nowMs)
                {
                    n++;
                }
            }
            return n;
        }
    }

    private Book book;
    private final List<byte[]> sent = new ArrayList<>();
    /** Whether toxcore takes what goes (false: as for a friend it has no link to). */
    private boolean taken = true;

    @Before
    public void book()
    {
        book = new Book();
        AutoDeleteFriend.useStoreForTest(book);
        AutoDeleteFriend.useSenderForTest((pubkey, packet) -> {
            assertEquals(THEM, pubkey);
            sent.add(packet);
            return taken;
        });
    }

    @After
    public void database()
    {
        AutoDeleteFriend.useStoreForTest(new AutoDeleteBook.DatabaseStore());
        AutoDeleteFriend.useSenderForTest(null);
    }

    private static Message theirs(final long sentMs, final long arrivedMs)
    {
        final Message m = new Message();
        m.tox_friendpubkey = THEM;
        m.direction = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.msg_idv3_hash = "C0FFEE4242424242424242424242424242424242424242424242424242424242";
        m.sent_timestamp = sentMs;
        m.rcvd_timestamp = arrivedMs;
        return m;
    }

    @Test
    public void a_timer_that_comes_is_taken_kept_and_answered_once()
    {
        final byte[] p = AutoDelete.timerPacket(AutoDelete.WEEK, 1, NOW - 1000, false, false);
        final AutoDelete.Outcome o = AutoDeleteFriend.take(THEM, US_LOWER, p, p.length);
        assertNotNull(o);
        assertEquals(AutoDelete.THEIR_SET, o.line);
        assertTrue("answered, so the contact knows it was taken", o.sends);
        final AutoDeleteBook.Held held = AutoDeleteFriend.held(THEM);
        assertEquals(AutoDelete.WEEK, held.timer.period);
        assertEquals(AutoDelete.Timer.THEM, held.timer.changer);
        assertEquals(1, held.changes.size());
        final AutoDelete.Outcome again = AutoDeleteFriend.take(THEM, US_LOWER, p, p.length);
        assertNull("the same change is no news", again.line);
        assertFalse("and no answer", again.sends);
    }

    @Test
    public void our_change_waits_for_the_contact_to_send_it_back()
    {
        final AutoDelete.Outcome made = AutoDeleteFriend.change(THEM, AutoDelete.DAY, false);
        assertEquals(AutoDelete.OUR_SET, made.line);
        assertEquals(Boolean.FALSE, AutoDeleteFriend.held(THEM).confirmed);
        assertEquals("our change went to the person", 1, sent.size());
        assertEquals(AutoDelete.hex(AutoDelete.timerPacket(made.held)), AutoDelete.hex(sent.get(0)));
        final byte[] echo = AutoDelete.timerPacket(made.held.period, made.held.version, made.held.atMs, true, false);
        final AutoDelete.Outcome o = AutoDeleteFriend.take(THEM, US_LOWER, echo, echo.length);
        assertNull(o.line);
        assertEquals(Boolean.TRUE, AutoDeleteFriend.held(THEM).confirmed);
    }

    @Test
    public void saved_messages_have_no_timer()
    {
        final byte[] p = AutoDelete.timerPacket(AutoDelete.WEEK, 1, NOW, false, false);
        assertNull(AutoDeleteFriend.take(FavoritesChatHelper.CHAT_ID, US_LOWER, p, p.length));
        assertNull(AutoDeleteFriend.take(THEM, null, p, p.length));
        final String id = TRIFAGlobals.global_my_toxid;
        try
        {
            TRIFAGlobals.global_my_toxid = US_LOWER + "0000000000AA";
            assertNull("notes to ourselves have none", AutoDeleteFriend.take(US_LOWER, US_LOWER, p, p.length));
            assertNotNull(AutoDeleteFriend.take(THEM, US_LOWER, p, p.length));
        }
        finally
        {
            TRIFAGlobals.global_my_toxid = id;
        }
    }

    @Test
    public void the_lower_key_is_compared_byte_by_byte()
    {
        assertTrue(AutoDeleteFriend.meKeyLower(US_LOWER, THEM));
        assertFalse(AutoDeleteFriend.meKeyLower(THEM, US_LOWER));
        assertTrue(AutoDeleteFriend.meKeyLower("0a" + THEM.substring(2), THEM));
    }

    @Test
    public void the_end_of_a_message()
    {
        final List<AutoDelete.Change> changes = new ArrayList<>();
        changes.add(new AutoDelete.Change(1, AutoDelete.DAY, NOW - 3_600_000L));
        final AutoDeleteBook.Held on = new AutoDeleteBook.Held(
                new AutoDelete.Timer(AutoDelete.DAY, 1, AutoDelete.Timer.ME, NOW - 3_600_000L, false), true, changes);
        // theirs, with the end that came before it: counted from its sending
        final AutoDelete.EndPacket end = new AutoDelete.EndPacket(AutoDelete.KIND_TEXT, new byte[32], null,
                                                                  NOW / 1000, AutoDelete.WEEK);
        long[] got = AutoDeleteFriend.endOf(theirs(NOW, NOW + 2000), on, end);
        assertEquals(NOW + AutoDelete.WEEK * 1000, got[0]);
        assertEquals(1, got[1]);
        // theirs, without one: the kept changes, provisional
        got = AutoDeleteFriend.endOf(theirs(NOW, NOW + 2000), on, null);
        assertEquals(NOW + AutoDelete.DAY * 1000, got[0]);
        assertEquals(0, got[1]);
        // theirs, written before the timer: none
        got = AutoDeleteFriend.endOf(theirs(NOW - 7_200_000L, NOW), on, null);
        assertEquals(0L, got[0]);
        // ours, under the timer: from its msgV3 stamp in whole seconds, as the person counts it
        final Message ours = theirs(NOW + 999, 0);
        ours.direction = 1;
        got = AutoDeleteFriend.endOf(ours, on, null);
        assertEquals(NOW + AutoDelete.DAY * 1000, got[0]);
        assertEquals(1, got[1]);
        // ours, with no timer
        got = AutoDeleteFriend.endOf(ours, AutoDeleteBook.Held.NONE, null);
        assertEquals(0L, got[0]);
    }

    /**
     * KHANDAQ (the audit of MSG-34, 2f; section 6, rule 2): a text of ours that waited goes with the end its row was
     * written with, never with the timer held when it goes; a row written under none goes with none; a text written now
     * takes the timer held now. The resends hand the wrapper their row (TrifaToxService, the watchdog, the retry).
     */
    @Test
    public void a_text_that_waited_goes_with_the_end_it_was_written_with()
    {
        final long now = System.currentTimeMillis();
        final Message before = theirs(now - 60_000L, 0);
        before.direction = 1;
        AutoDeleteFriend.inserted(before, 6);
        AutoDeleteFriend.change(THEM, AutoDelete.DAY, false);
        final Message waited = theirs(now + 60_000L, 0);
        waited.direction = 1;
        AutoDeleteFriend.inserted(waited, 7);
        AutoDeleteFriend.change(THEM, AutoDelete.WEEK, false);
        final long seconds = waited.sent_timestamp / 1000L;
        assertEquals("the end it was written with", AutoDelete.DAY, AutoDeleteFriend.periodBefore(THEM, seconds, 7));
        assertEquals("written under none", 0L, AutoDeleteFriend.periodBefore(THEM, before.sent_timestamp / 1000L, 6));
        assertEquals("a text written now", AutoDelete.WEEK, AutoDeleteFriend.periodBefore(THEM, now / 1000L, -1L));
    }

    /**
     * KHANDAQ (the audit of MSG-34, 2g; section 6, rule 6): a call line ends by the changes kept, as a message
     * without an end of its own, and that end is never final: rejudge takes it again at each change, as it takes no
     * text of ours, whose end went to the person before it.
     */
    @Test
    public void a_call_line_is_judged_again_at_each_change()
    {
        final List<AutoDelete.Change> changes = new ArrayList<>();
        changes.add(new AutoDelete.Change(1, AutoDelete.DAY, NOW - 3_600_000L));
        final AutoDeleteBook.Held on = new AutoDeleteBook.Held(
                new AutoDelete.Timer(AutoDelete.DAY, 1, AutoDelete.Timer.ME, NOW - 3_600_000L, false), true, changes);
        final Message call = theirs(NOW, 0);
        call.direction = 1;
        call.message_id = -1;
        call.resend_count = HelperCall.LOCAL_CALL_LOG_RESEND_COUNT;
        long[] end = AutoDeleteFriend.endOf(call, on, null);
        assertEquals(NOW + AutoDelete.DAY * 1000, end[0]);
        assertEquals("judged again at each change", 0, end[1]);
        final Message text = theirs(NOW, 0);
        text.direction = 1;
        text.message_id = 5;
        end = AutoDeleteFriend.endOf(text, on, null);
        assertEquals(NOW + AutoDelete.DAY * 1000, end[0]);
        assertEquals("a text of ours: its end went before it", 1, end[1]);
    }

    @Test
    public void a_message_of_theirs_that_came_after_its_end_is_not_stored()
    {
        final byte[] p = AutoDelete.timerPacket(AutoDelete.HOUR, 1, 1000L, false, false);
        AutoDeleteFriend.take(THEM, US_LOWER, p, p.length);
        final long now = System.currentTimeMillis();
        assertTrue("written 2 hours ago under a timer of an hour",
                   AutoDeleteFriend.refuses(theirs(now - 7_200_000L, now)));
        assertFalse("written a minute ago", AutoDeleteFriend.refuses(theirs(now - 60_000L, now)));
        final Message ours = theirs(now - 7_200_000L, now);
        ours.direction = 1;
        assertFalse("ours are ours to send", AutoDeleteFriend.refuses(ours));
        final Message file = theirs(now - 7_200_000L, now);
        file.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        assertFalse("a file is stored with its transfer and goes by the sweep", AutoDeleteFriend.refuses(file));
    }

    @Test
    public void the_end_that_came_first_waits_for_its_message_and_decides()
    {
        final long now = System.currentTimeMillis();
        final Message m = theirs(now - 3 * 3_600_000L, now);
        // no timer here; the end of an hour came before the message: it was gone two hours ago
        AutoDeleteFriend.hold(THEM, m.msg_idv3_hash,
                              new AutoDelete.EndPacket(AutoDelete.KIND_TEXT, AutoDelete.unhex(m.msg_idv3_hash), null,
                                                       m.sent_timestamp / 1000, AutoDelete.HOUR));
        assertTrue(AutoDeleteFriend.refuses(m));
        assertFalse("it was used up", AutoDeleteFriend.refuses(m));
    }

    @Test
    public void a_message_past_its_end_is_shown_nowhere_before_the_sweep_took_it()
    {
        final long now = System.currentTimeMillis();
        final String chat = AutoDeleteBook.personChat(THEM);
        book.putEnd(chat, 7, now - 1000, true);
        book.putEnd(chat, 8, now + 3_600_000L, true);
        final Message ended = theirs(now - 7_200_000L, now - 7_200_000L);
        ended.id = 7;
        final Message going = theirs(now - 60_000L, now - 60_000L);
        going.id = 8;
        final Message plain = theirs(now - 60_000L, now - 60_000L);
        plain.id = 9;
        assertTrue(AutoDeleteFriend.hidden(ended));
        assertFalse(AutoDeleteFriend.hidden(going));
        assertFalse(AutoDeleteFriend.hidden(plain));
        final List<Message> rows = new ArrayList<>();
        rows.add(ended);
        rows.add(going);
        rows.add(plain);
        final List<Message> shown = AutoDeleteFriend.shown(rows);
        assertEquals(2, shown.size());
        assertEquals(8L, shown.get(0).id);
        assertEquals("the unread count leaves it out", 2, AutoDeleteFriend.unread(THEM, 3));
        assertEquals("Saved Messages counts as it counts", 3, AutoDeleteFriend.unread(FavoritesChatHelper.CHAT_ID, 3));
    }

    @Test
    public void the_choices_say_whether_the_person_has_our_change()
    {
        final AutoDeleteBook.Held ours = new AutoDeleteBook.Held(
                new AutoDelete.Timer(AutoDelete.DAY, 2, AutoDelete.Timer.ME, NOW, false), Boolean.FALSE,
                new ArrayList<>());
        assertEquals("not taken yet", AutoDeleteFriend.WAITING, AutoDeleteFriend.unconfirmed(ours, NOW));
        assertEquals("taken 30 s ago", AutoDeleteFriend.WAITING,
                     AutoDeleteFriend.unconfirmed(ours.sent(NOW - 30_000L), NOW));
        assertEquals("taken a minute ago, nothing back, online or not", AutoDeleteFriend.UNSUPPORTED,
                     AutoDeleteFriend.unconfirmed(ours.sent(NOW - 60_000L), NOW));
        assertEquals("sent back", AutoDeleteFriend.CONFIRMED,
                     AutoDeleteFriend.unconfirmed(ours.sent(NOW - 600_000L).confirming(Boolean.TRUE), NOW));
        final AutoDeleteBook.Held theirs = new AutoDeleteBook.Held(
                new AutoDelete.Timer(AutoDelete.DAY, 2, AutoDelete.Timer.THEM, NOW, false), Boolean.FALSE,
                new ArrayList<>(), NOW - 600_000L);
        assertEquals("their change says nothing", AutoDeleteFriend.CONFIRMED,
                     AutoDeleteFriend.unconfirmed(theirs, NOW));
    }

    /**
     * KHANDAQ (the audit of MSG-34, 2e; section 11, rule 3; as the desktop's People): the minute of `unsupported`
     * counts from when toxcore took our timer, never from a send it refused, and runs again for each change of ours;
     * a change taken less than a minute before the person went offline waits for their next connection, one they had a
     * minute online to answer stays unsupported offline and across a start (it is kept), a connection does not start
     * its minute again, and the time goes once they send it back. The row of an open chat hears each of these.
     */
    /** A time of a send long before any test runs. */
    private static final long STALE = 1_000_000_000_000L;

    /** What the book holds for THEM, written as a start would read it. */
    private void keep(final AutoDeleteBook.Held held)
    {
        book.timers.put(AutoDeleteBook.personChat(THEM), AutoDeleteBook.encode(held));
    }

    @Test
    public void the_minute_of_unsupported_counts_from_a_timer_toxcore_took()
    {
        final List<String> heard = new ArrayList<>();
        final AutoDeleteFriend.Watcher watcher = heard::add;
        AutoDeleteFriend.watch(watcher);
        try
        {
            taken = false;
            AutoDeleteFriend.change(THEM, AutoDelete.DAY, false);
            assertEquals("it went", 1, sent.size());
            assertEquals("refused: no minute", 0L, AutoDeleteFriend.held(THEM).sentAtMs);
            AutoDeleteFriend.onFriendOnline(-1, THEM);
            assertEquals("refused again", 0L, AutoDeleteFriend.held(THEM).sentAtMs);
            taken = true;
            AutoDeleteFriend.onFriendOnline(-1, THEM);
            assertTrue("taken: its minute runs", AutoDeleteFriend.held(THEM).sentAtMs > 0L);
            // A change of ours has a minute of its own, whatever the one before had.
            keep(AutoDeleteFriend.held(THEM).sent(STALE));
            AutoDeleteFriend.change(THEM, AutoDelete.WEEK, false);
            final long at = AutoDeleteFriend.held(THEM).sentAtMs;
            assertTrue("a change of ours: its own minute", at > STALE);
            heard.clear();
            // Offline 30 s after: it waits for the next connection.
            AutoDeleteFriend.offline(THEM, at + 30_000L);
            assertEquals(0L, AutoDeleteFriend.held(THEM).sentAtMs);
            assertEquals("the row hears it", 1, heard.size());
            assertEquals(AutoDeleteFriend.WAITING,
                         AutoDeleteFriend.unconfirmed(AutoDeleteFriend.held(THEM), at + 600_000L));
            // Back online, taken again, and offline after a minute without an answer: it stays unsupported.
            AutoDeleteFriend.onFriendOnline(-1, THEM);
            final long again = AutoDeleteFriend.held(THEM).sentAtMs;
            assertTrue(again > 0L);
            AutoDeleteFriend.offline(THEM, again + 61_000L);
            assertEquals(again, AutoDeleteFriend.held(THEM).sentAtMs);
            assertEquals(AutoDeleteFriend.UNSUPPORTED,
                         AutoDeleteFriend.unconfirmed(AutoDeleteFriend.held(THEM), again + 600_000L));
            // Kept: a start reads it back as it was; the next connection leaves its minute as it is.
            assertEquals(again, AutoDeleteBook.decode(book.timers.get(AutoDeleteBook.personChat(THEM))).sentAtMs);
            keep(AutoDeleteFriend.held(THEM).sent(STALE));
            AutoDeleteFriend.onFriendOnline(-1, THEM);
            assertEquals(STALE, AutoDeleteFriend.held(THEM).sentAtMs);
            assertEquals(AutoDeleteFriend.UNSUPPORTED,
                         AutoDeleteFriend.unconfirmed(AutoDeleteFriend.held(THEM), System.currentTimeMillis()));
            // Sent back: confirmed, and the time of the send goes.
            final AutoDelete.Timer held = AutoDeleteFriend.held(THEM).timer;
            assertEquals("the timer stays ours", AutoDelete.WEEK, held.period);
            final byte[] echo = AutoDelete.timerPacket(held.period, held.version, held.atMs, true, false);
            AutoDeleteFriend.take(THEM, US_LOWER, echo, echo.length);
            assertEquals(Boolean.TRUE, AutoDeleteFriend.held(THEM).confirmed);
            assertEquals(0L, AutoDeleteFriend.held(THEM).sentAtMs);
            assertEquals(AutoDeleteFriend.CONFIRMED,
                         AutoDeleteFriend.unconfirmed(AutoDeleteFriend.held(THEM), again + 600_000L));
        }
        finally
        {
            AutoDeleteFriend.unwatch(watcher);
        }
    }

    @Test
    public void a_service_line_of_the_timer_is_a_local_row_that_never_ends()
    {
        final Message line = theirs(NOW, NOW);
        line.direction = 1;
        line.message_id = -1;
        line.resend_count = AutoDeleteFriend.LINE_RESEND_COUNT;
        assertTrue(AutoDeleteFriend.isLine(line));
        final Message text = theirs(NOW, NOW);
        text.direction = 1;
        text.message_id = -1;
        assertFalse(AutoDeleteFriend.isLine(text));
        final Message call = theirs(NOW, NOW);
        call.direction = 1;
        call.message_id = -1;
        call.resend_count = HelperCall.LOCAL_CALL_LOG_RESEND_COUNT;
        assertFalse(AutoDeleteFriend.isLine(call));
        // a timer of a day is held: the line still gets no end
        final byte[] p = AutoDelete.timerPacket(AutoDelete.DAY, 1, 1000L, false, false);
        AutoDeleteFriend.take(THEM, US_LOWER, p, p.length);
        line.id = 41;
        AutoDeleteFriend.inserted(line, 41);
        assertNull(book.end(AutoDeleteBook.personChat(THEM), 41));
    }

    @Test
    public void talkback_names_nobody_before_a_service_line_of_the_timer()
    {
        // MSG-34 by hand (15.12.2026): a line of their change, a local row of ours as every line is, was heard as
        // "You, 9:28 PM, Alpha34 set messages to auto-delete after 2 minutes".
        final Message line = theirs(NOW, NOW);
        line.direction = 1;
        line.message_id = -1;
        line.resend_count = AutoDeleteFriend.LINE_RESEND_COUNT;
        assertFalse("a service line names nobody", AirTranscript.speaksAuthor(line));
        final Message ours = theirs(NOW, NOW);
        ours.direction = 1;
        assertTrue("a text of ours is said to be ours", AirTranscript.speaksAuthor(ours));
        assertTrue("a text of theirs is said to be theirs", AirTranscript.speaksAuthor(theirs(NOW, NOW)));
        final Message call = theirs(NOW, NOW);
        call.direction = 1;
        call.message_id = -1;
        call.resend_count = HelperCall.LOCAL_CALL_LOG_RESEND_COUNT;
        assertFalse("a call line names nobody, as before", AirTranscript.speaksAuthor(call));
        final Message note = theirs(NOW, NOW);
        note.tox_friendpubkey = FavoritesChatHelper.CHAT_ID;
        note.direction = 1;
        assertFalse("a note of Saved Messages names nobody, as before", AirTranscript.speaksAuthor(note));
    }

    @Test
    public void ends_that_wait_are_bounded_for_each_contact()
    {
        final long now = System.currentTimeMillis();
        for (int i = 0; i < AutoDeleteFriend.PENDING_MOST + 10; i++)
        {
            final String anchor = String.format(java.util.Locale.ROOT, "%064X", i + 1);
            AutoDeleteFriend.hold(THEM, anchor, new AutoDelete.EndPacket(AutoDelete.KIND_TEXT, AutoDelete.unhex(anchor),
                                                                         null, (now - 7_200_000L) / 1000,
                                                                         AutoDelete.HOUR));
        }
        final Message first = theirs(now - 7_200_000L, now);
        first.msg_idv3_hash = String.format(java.util.Locale.ROOT, "%064X", 1);
        assertFalse("the oldest went", AutoDeleteFriend.refuses(first));
        final Message last = theirs(now - 7_200_000L, now);
        last.msg_idv3_hash = String.format(java.util.Locale.ROOT, "%064X", AutoDeleteFriend.PENDING_MOST + 10);
        assertTrue("the newest stays", AutoDeleteFriend.refuses(last));
    }
}
