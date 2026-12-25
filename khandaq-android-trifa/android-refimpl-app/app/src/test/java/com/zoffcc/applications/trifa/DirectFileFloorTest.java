package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.function.LongUnaryOperator;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 4.5): a file of ours to a person stands after the text sent to them
 * before it, and a text written after the file stands after it. The messages of a text are a second apart and may run
 * ahead of the clock (DirectTextStamps), and the row of a file was dated by the clock, so a file sent or forwarded
 * right after a text of several messages stood among them in the author's log. Now a file is dated no earlier than
 * MIN_GAP_MS after the last of them, the files of one Send a millisecond apart, and a file dated past the clock holds
 * the next text after it. A file with no text ahead of the clock is dated by the clock and moves no text, as before;
 * the copies date it then (OutgoingFilePreparation.Registry), and a file of one person never moves those of another.
 */
public class DirectFileFloorTest
{
    private static final String FRIEND = "C3D4E5F60718293A4B5C6D7E8F90A1B2C3D4E5F60718293A4B5C6D7E8F90A1B2";
    private static final String OTHER = "3C4B5A69788796A5B4C3D2E1F00F1E2D3C4B5A69788796A5B4C3D2E1F00F1E2D";
    private static final long NOW = 1_766_650_000_250L;

    @Test
    public void a_file_right_after_a_text_of_three_messages_stands_101_ms_past_the_last_of_them()
    {
        final DirectTextStamps stamps = new DirectTextStamps();
        final long first = stamps.firstSentTimestamp(FRIEND, 3, NOW);
        final long last = MessageSplitter.partSentTimestamp(first, 2);
        assertTrue("the text runs ahead of the clock", last > NOW + 1_000L);
        // Sent or forwarded a moment after it, while its messages still say seconds to come.
        assertEquals(last + DirectTextStamps.MIN_GAP_MS, file(stamps, FRIEND, NOW + 300L));
    }

    @Test
    public void a_text_written_after_such_a_file_goes_after_it_in_a_later_second()
    {
        final DirectTextStamps stamps = new DirectTextStamps();
        // A text whose last message is late in its second: the file after it is in the next one, where a text
        // written after the last message alone would go too.
        final long late = NOW + 700L;
        final long last = MessageSplitter.partSentTimestamp(stamps.firstSentTimestamp(FRIEND, 3, late), 2);
        final long file = file(stamps, FRIEND, late + 300L);
        assertEquals("the file in the second after its last message", last / 1000L + 1L, file / 1000L);
        final long caption = stamps.firstSentTimestamp(FRIEND, 1, late + 320L);
        assertTrue("the text stands after the file", caption - file >= DirectTextStamps.MIN_GAP_MS);
        assertEquals("in a later second, as after a text", file / 1000L + 1L, caption / 1000L);
        // A longer text after it goes on from there, a second a message.
        final long longer = stamps.firstSentTimestamp(FRIEND, 2, late + 340L);
        assertEquals(caption / 1000L + 1L, longer / 1000L);
    }

    @Test
    public void a_file_with_no_text_ahead_of_the_clock_is_dated_by_the_clock_and_moves_no_text()
    {
        final DirectTextStamps stamps = new DirectTextStamps();
        // The first message to the person: a file, and its caption written 5 ms later, each at the clock.
        assertEquals(NOW, file(stamps, FRIEND, NOW));
        assertEquals(NOW + 5L, stamps.firstSentTimestamp(FRIEND, 1, NOW + 5L));
        // After a text whose messages the clock has passed: the file and the text after it at the clock too.
        stamps.firstSentTimestamp(OTHER, 2, NOW - 60_000L);
        assertEquals(NOW, file(stamps, OTHER, NOW));
        assertEquals(NOW + 5L, stamps.firstSentTimestamp(OTHER, 1, NOW + 5L));
    }

    @Test
    public void the_files_of_a_send_after_a_text_are_a_millisecond_apart_and_a_text_after_them_follows_the_last()
    {
        final DirectTextStamps stamps = new DirectTextStamps();
        final long last = MessageSplitter.partSentTimestamp(stamps.firstSentTimestamp(FRIEND, 2, NOW), 1);
        final long a = file(stamps, FRIEND, NOW + 40L);
        final long b = file(stamps, FRIEND, NOW + 40L);
        final long c = file(stamps, FRIEND, NOW + 41L);
        assertEquals(last + DirectTextStamps.MIN_GAP_MS, a);
        assertEquals(a + 1L, b);
        assertEquals(b + 1L, c);
        assertTrue(stamps.firstSentTimestamp(FRIEND, 1, NOW + 60L) - c >= DirectTextStamps.MIN_GAP_MS);
    }

    @Test
    public void the_copies_keep_the_files_of_a_send_apart_and_no_floor_of_one_person_reaches_another()
    {
        final DirectTextStamps stamps = new DirectTextStamps();
        final OutgoingFilePreparation.Registry copies = new OutgoingFilePreparation.Registry();
        // With nothing ahead of the clock the copies date the files of a Send, a millisecond apart, as before.
        assertEquals(NOW, file(stamps, FRIEND, NOW, copies::sentTimestamp));
        assertEquals(NOW + 1L, file(stamps, FRIEND, NOW, copies::sentTimestamp));
        // After a text of three messages the file stands past it, and the copies, which date the files of every
        // person, are not moved by it: a file to another person written then is dated by the clock.
        final long first = stamps.firstSentTimestamp(FRIEND, 3, NOW + 10L);
        assertTrue("the text goes after the files", first > NOW + 1L);
        final long last = MessageSplitter.partSentTimestamp(first, 2);
        final long sent = file(stamps, FRIEND, NOW + 20L, copies::sentTimestamp);
        assertEquals(last + DirectTextStamps.MIN_GAP_MS, sent);
        assertEquals(NOW + 30L, file(stamps, OTHER, NOW + 30L, copies::sentTimestamp));
        // A text written next to the person goes after the file.
        assertTrue(stamps.firstSentTimestamp(FRIEND, 1, NOW + 40L) - sent >= DirectTextStamps.MIN_GAP_MS);
    }

    @Test
    public void a_file_waits_for_the_texts_of_its_own_person_alone_and_not_for_one_an_hour_ahead()
    {
        final DirectTextStamps stamps = new DirectTextStamps();
        final long last = MessageSplitter.partSentTimestamp(stamps.firstSentTimestamp(FRIEND, 3, NOW), 2);
        assertEquals("a file to another person", NOW + 300L, file(stamps, OTHER, NOW + 300L));
        assertEquals("the key in small letters is the same person", last + DirectTextStamps.MIN_GAP_MS,
                     file(stamps, FRIEND.toLowerCase(Locale.ROOT), NOW + 300L));
        // A clock set back by an hour or more lets the texts before it go, as it does for a text.
        final DirectTextStamps back = new DirectTextStamps();
        back.sentAt(FRIEND, NOW + 3_605_000L);
        assertEquals(NOW, file(back, FRIEND, NOW));
        final DirectTextStamps near = new DirectTextStamps();
        near.sentAt(FRIEND, NOW + 3_590_000L);
        assertEquals(NOW + 3_590_000L + DirectTextStamps.MIN_GAP_MS, file(near, FRIEND, NOW));
    }

    /**
     * Texts and Sends of files in bursts, written one after another: every row stands where it was written, and the
     * wake of a text, and of the first file after a text, finds its own row, as for two texts (DirectTextStampsTest).
     */
    @Test
    public void every_row_stands_where_it_was_written_and_a_wake_finds_its_own()
    {
        final DirectTextStamps stamps = new DirectTextStamps();
        final OutgoingFilePreparation.Registry copies = new OutgoingFilePreparation.Registry();
        final List<Long> rows = new ArrayList<>();
        final List<Long> ownWakes = new ArrayList<>();
        final Random random = new Random(2512L);
        long now = NOW;
        boolean afterText = false;
        boolean afterFileAtClock = false;
        for (int i = 0; i < 2_000; i++)
        {
            now += 1 + ((random.nextInt(6) == 0) ? 2_000 + random.nextInt(30_000) : random.nextInt(150));
            if (random.nextInt(3) == 0)
            {
                final int files = 1 + random.nextInt(4);
                for (int f = 0; f < files; f++)
                {
                    final long sent = file(stamps, FRIEND, now, copies::sentTimestamp);
                    rows.add(sent);
                    if ((f == 0) && afterText)
                    {
                        ownWakes.add(sent);
                    }
                    afterFileAtClock = (sent == now);
                }
                afterText = false;
                continue;
            }
            final int parts = 1 + random.nextInt((random.nextInt(8) == 0) ? 12 : 3);
            final long first = stamps.firstSentTimestamp(FRIEND, parts, now);
            for (int p = 0; p < parts; p++)
            {
                final long sent = MessageSplitter.partSentTimestamp(first, p);
                rows.add(sent);
                // After a file at the clock a text may stand within its window, as before.
                if ((p > 0) || !afterFileAtClock)
                {
                    ownWakes.add(sent);
                }
            }
            afterText = true;
            afterFileAtClock = false;
        }
        for (int i = 1; i < rows.size(); i++)
        {
            assertTrue("rows out of order at " + i, rows.get(i) > rows.get(i - 1));
        }
        assertTrue(ownWakes.size() > 1_000);
        for (final long row : ownWakes)
        {
            assertEquals("the wake for " + row + " counts on another row", row, wakeRow(rows, row));
        }
    }

    // ---- the new code, by reflection: these tests were written before it ----

    /** DirectTextStamps.fileSentTimestamp: the sent time of a file of ours to friendPubkey written at nowMs. */
    static long file(final DirectTextStamps stamps, final String friendPubkey, final long nowMs)
    {
        return (long) call(stamps, new Class<?>[]{String.class, long.class}, friendPubkey, nowMs);
    }

    /** As above, the copies of its Send dating it on from its floor. */
    static long file(final DirectTextStamps stamps, final String friendPubkey, final long nowMs,
                     final LongUnaryOperator copies)
    {
        return (long) call(stamps, new Class<?>[]{String.class, long.class, LongUnaryOperator.class}, friendPubkey,
                           nowMs, copies);
    }

    private static Object call(final DirectTextStamps stamps, final Class<?>[] types, final Object... args)
    {
        final Method method;
        try
        {
            method = DirectTextStamps.class.getDeclaredMethod("fileSentTimestamp", types);
        }
        catch (NoSuchMethodException e)
        {
            throw new AssertionError("no DirectTextStamps.fileSentTimestamp (docs/LONG-TEXTS.md 4.5)");
        }
        method.setAccessible(true);
        try
        {
            return method.invoke(stamps, args);
        }
        catch (InvocationTargetException e)
        {
            final Throwable cause = e.getCause();
            if (cause instanceof RuntimeException)
            {
                throw (RuntimeException) cause;
            }
            if (cause instanceof Error)
            {
                throw (Error) cause;
            }
            throw new AssertionError(cause);
        }
        catch (IllegalAccessException e)
        {
            throw new AssertionError(e);
        }
    }

    /**
     * The row HelperMessage.outgoing_message_for_wake finds for a wake for sent time ts: the earliest of the person's
     * sent rows in the window around it, both ends taken in (DirectTextStampsTest).
     */
    private static long wakeRow(final List<Long> rows, final long ts)
    {
        long found = -1L;
        for (final long row : rows)
        {
            if ((row >= ts - TRIFAGlobals.PUSH_URL_TRIGGER_GET_MESSAGE_FOR_delta_ms_prev)
                && (row <= ts + TRIFAGlobals.PUSH_URL_TRIGGER_GET_MESSAGE_FOR_delta_ms_after)
                && ((found < 0L) || (row < found)))
            {
                found = row;
            }
        }
        return found;
    }
}
