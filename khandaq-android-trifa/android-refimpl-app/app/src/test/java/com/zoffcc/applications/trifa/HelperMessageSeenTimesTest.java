package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (wave 1, 30.11.2026): when our message was read, for the footer of its menu ("read today at 15:32"): the
 * moment the first seen that covered it reached us, kept beside the watermark (HelperMessageSeen), over a restart; a
 * message read before this build is read with no time.
 */
public class HelperMessageSeenTimesTest
{
    private static final String FRIEND = "A1B2C3D4E5F60718293A4B5C6D7E8F90A1B2C3D4E5F60718293A4B5C6D7E8F90";
    private static final String OTHER = "0F1E2D3C4B5A69788796A5B4C3D2E1F00F1E2D3C4B5A69788796A5B4C3D2E1F0";
    private static final String TIMES = HelperMessageSeen.SEEN_TIMES_KEY_PREFIX + FRIEND;

    @After
    public void tearDown()
    {
        HelperMessageSeen.resetForTest(new Store(), new Port());
    }

    @Test
    public void each_message_reads_when_the_first_seen_that_covered_it_came()
    {
        final Store store = new Store();
        final HelperMessageSeen.Watermarks marks = new HelperMessageSeen.Watermarks(store);
        assertTrue(marks.advance(FRIEND, 2000L, 100_000L));
        assertTrue(marks.advance(FRIEND, 5000L, 200_000L));
        // An older anchor moves nothing and changes no time.
        assertFalse(marks.advance(FRIEND, 4000L, 300_000L));
        assertTrue(marks.advance(FRIEND, 9000L, 400_000L));

        assertEquals(100_000L, marks.seenAt(FRIEND, 1000L));
        assertEquals(100_000L, marks.seenAt(FRIEND, 2000L));
        assertEquals(200_000L, marks.seenAt(FRIEND, 2001L));
        assertEquals(200_000L, marks.seenAt(FRIEND, 4000L));
        assertEquals(400_000L, marks.seenAt(FRIEND, 9000L));
        // Not read yet, or not ours to know.
        assertEquals(0L, marks.seenAt(FRIEND, 9001L));
        assertEquals(0L, marks.seenAt(OTHER, 1000L));
        assertEquals(0L, marks.seenAt(FRIEND, 0L));

        // A new process reads the same.
        final HelperMessageSeen.Watermarks restarted = new HelperMessageSeen.Watermarks(store);
        assertEquals(200_000L, restarted.seenAt(FRIEND.toLowerCase(), 3000L));
        assertEquals("2000:100000,5000:200000,9000:400000", store.values.get(TIMES));
    }

    @Test
    public void what_was_read_before_this_build_is_read_with_no_time()
    {
        final Store store = new Store();
        store.values.put(HelperMessageSeen.WATERMARK_KEY_PREFIX + FRIEND, "5000");
        final HelperMessageSeen.Watermarks marks = new HelperMessageSeen.Watermarks(store);
        assertEquals(0L, marks.seenAt(FRIEND, 4000L));

        assertTrue(marks.advance(FRIEND, 8000L, 700_000L));
        assertEquals(0L, marks.seenAt(FRIEND, 5000L));
        assertEquals(700_000L, marks.seenAt(FRIEND, 5001L));
        assertEquals("5000:0,8000:700000", store.values.get(TIMES));
    }

    @Test
    public void the_times_are_bounded_and_the_oldest_lose_their_time_first()
    {
        final Store store = new Store();
        final HelperMessageSeen.Watermarks marks = new HelperMessageSeen.Watermarks(store);
        for (int i = 1; i <= HelperMessageSeen.SEEN_STEPS_MAX + 6; i++)
        {
            assertTrue(marks.advance(FRIEND, i * 1000L, i * 10_000L));
        }
        assertEquals(HelperMessageSeen.SEEN_STEPS_MAX, store.values.get(TIMES).split(",").length);
        // The oldest steps became one with no time; the newest kept theirs.
        assertEquals(0L, marks.seenAt(FRIEND, 1000L));
        assertEquals(0L, marks.seenAt(FRIEND, 7000L));
        assertEquals(80_000L, marks.seenAt(FRIEND, 8000L));
        assertEquals((HelperMessageSeen.SEEN_STEPS_MAX + 6) * 10_000L,
                     marks.seenAt(FRIEND, (HelperMessageSeen.SEEN_STEPS_MAX + 6) * 1000L));
    }

    @Test
    public void a_damaged_record_keeps_what_still_reads_and_the_contact_removed_takes_it_away()
    {
        assertEquals(30L, HelperMessageSeen.seenStepAt("x,1000:10,oops:5,3000:30,2000:20", 2500L));
        assertEquals(10L, HelperMessageSeen.seenStepAt("1000:10,1000:99", 1000L));
        assertEquals(0L, HelperMessageSeen.seenStepAt(null, 1000L));
        assertEquals(0L, HelperMessageSeen.seenStepAt("", 1000L));
        assertEquals("1000:10", HelperMessageSeen.addSeenStep("garbage", 0L, 1000L, 10L));
        // A step that does not move the watermark adds nothing.
        assertEquals("1000:10", HelperMessageSeen.addSeenStep("1000:10", 1000L, 900L, 50L));

        final Store store = new Store();
        final HelperMessageSeen.Watermarks marks = new HelperMessageSeen.Watermarks(store);
        marks.advance(FRIEND, 2000L, 100_000L);
        marks.forget(FRIEND);
        assertFalse(store.values.containsKey(TIMES));
        assertEquals(0L, marks.seenAt(FRIEND, 1000L));
    }

    @Test
    public void the_footer_asks_through_the_message()
    {
        final Store store = new Store();
        HelperMessageSeen.resetForTest(store, new Port());
        store.values.put(HelperMessageSeen.WATERMARK_KEY_PREFIX + FRIEND, "3000");
        store.values.put(TIMES, "1000:0,3000:123456");

        final Message own = new Message();
        own.direction = 1;
        own.tox_friendpubkey = FRIEND;
        own.sent_timestamp = 2500L;
        assertEquals(123456L, HelperMessageSeen.seenAt(own));
        own.sent_timestamp = 900L;
        assertEquals(0L, HelperMessageSeen.seenAt(own));
        // Theirs has no read time of ours.
        own.direction = 0;
        own.sent_timestamp = 2500L;
        assertEquals(0L, HelperMessageSeen.seenAt(own));
        assertEquals(0L, HelperMessageSeen.seenAt(null));
    }

    /** g_opts, as a map. */
    private static final class Store implements HelperMessageSeen.Store
    {
        final Map<String, String> values = new HashMap<>();

        @Override
        public boolean ready()
        {
            return true;
        }

        @Override
        public String get(final String key)
        {
            return values.get(key);
        }

        @Override
        public void set(final String key, final String value)
        {
            values.put(key, value);
        }

        @Override
        public void delete(final String key)
        {
            values.remove(key);
        }
    }

    /** No toxcore: nothing is sent from here. */
    private static final class Port implements HelperMessageSeen.Port
    {
        @Override
        public boolean connected(final String publicKey)
        {
            return false;
        }

        @Override
        public boolean send(final String publicKey, final byte[] packet)
        {
            return false;
        }

        @Override
        public long now()
        {
            return 0L;
        }

        @Override
        public void schedule(final Runnable work, final long delayMs)
        {
        }

        @Override
        public void log(final String line)
        {
        }
    }
}
