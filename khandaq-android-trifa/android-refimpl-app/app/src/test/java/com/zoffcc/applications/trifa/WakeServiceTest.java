package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.khandaq.messenger.WakePlan;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.TreeMap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (NOT-03, docs/WAKE.md section 3): WakeService over a bed of the test's own: a clock, the service's loop as
 * tasks by time, requests answered from a script (or held, for W8), and the facts as the test sets them. What the
 * service sends is what WakePlan says, at the times a phone sees: a poke waits 300 ms, so the first wake of a text gets
 * through a moment after the text, and W5 then uses its 45 s slot without a wake (as the walk of iOS found).
 */
public class WakeServiceTest
{
    private static final long T0 = 1_765_700_000_000L;
    /** A route address of the contract of the contact's own: its key in hex, filled with zeros to 32. */
    private static String address(final String key)
    {
        final StringBuilder route = new StringBuilder();
        for (final byte b : key.getBytes(java.nio.charset.StandardCharsets.US_ASCII))
        {
            route.append(String.format("%02x", b));
        }
        while (route.length() < 32)
        {
            route.append('0');
        }
        return "https://push.khandaq.org/wake?r=" + route;
    }

    /** The world, the loop and the senders of one test. */
    static final class Bed implements WakeService.World, WakeService.Loop, WakeService.Senders
    {
        long now = T0;
        boolean node = true;
        boolean push = true;
        final Map<String, WakeService.Fact> facts = new TreeMap<>();
        final Map<String, String> keyOf = new HashMap<>();
        /** "seconds after T0 contact" of every request, in order. */
        final List<String> sent = new ArrayList<>();
        /** "contact@seconds after T0 of the text" of every preview of a text a wake asked for. */
        final List<String> previews = new ArrayList<>();
        /** "contact event id" of every call preview a wake asked for (W10). */
        final List<String> calls = new ArrayList<>();
        final Deque<Integer> answers = new ArrayDeque<>();
        boolean hold;
        final List<Runnable> held = new ArrayList<>();
        int mostInFlight;
        int inFlightNow;
        final List<String> log = new ArrayList<>();
        final Map<String, String> store = new HashMap<>();
        final WakeAddressBook book = new WakeAddressBook(new WakeAddressBook.Store()
        {
            @Override
            public String load()
            {
                return store.get("book");
            }

            @Override
            public void save(final String text)
            {
                store.put("book", text);
            }
        });
        final WakeService service = new WakeService(book, this, this, this);
        private long sequence;
        private final PriorityQueue<long[]> order = new PriorityQueue<>((x, y) -> (x[0] != y[0])
                                                                                ? Long.compare(x[0], y[0])
                                                                                : Long.compare(x[1], y[1]));
        private final Map<Long, Runnable> tasks = new HashMap<>();

        void contact(final String key, final boolean online, final long waitingSince)
        {
            keyOf.put(address(key), key);
            facts.put(key, new WakeService.Fact(key, online, waitingSince, address(key)));
        }

        void gone(final String key)
        {
            facts.remove(key);
        }

        /** Runs every task due until {@code t}, the clock at each task's time. */
        void runUntil(final long t)
        {
            while (!order.isEmpty() && order.peek()[0] <= t)
            {
                final long[] next = order.poll();
                now = Math.max(now, next[0]);
                tasks.remove(next[1]).run();
            }
            now = Math.max(now, t);
        }

        void release()
        {
            final List<Runnable> now = new ArrayList<>(held);
            held.clear();
            for (final Runnable task : now)
            {
                task.run();
            }
        }

        @Override
        public List<WakeService.Fact> facts(final Set<String> keys)
        {
            final List<WakeService.Fact> out = new ArrayList<>();
            for (final WakeService.Fact fact : facts.values())
            {
                if (fact.waitingSince > 0L || keys.contains(fact.key))
                {
                    out.add(fact);
                }
            }
            return out;
        }

        @Override
        public boolean nodeOnline()
        {
            return node;
        }

        @Override
        public boolean pushOn()
        {
            return push;
        }

        @Override
        public PushPreviewSender.Preview textPreview(final String key, final long sentMs)
        {
            previews.add(key + "@" + ((sentMs - T0) / 1000.0));
            return null;
        }

        @Override
        public PushPreviewSender.Preview callPreview(final String key, final String callEventId)
        {
            calls.add(key + " " + callEventId);
            return null;
        }

        @Override
        public int send(final String address, final PushPreviewSender.Preview preview)
        {
            sent.add(((now - T0) / 1000.0) + " " + keyOf.get(address));
            inFlightNow--;
            final Integer answer = answers.poll();
            return (answer == null) ? 200 : answer;
        }

        @Override
        public long now()
        {
            return now;
        }

        @Override
        public void log(final String line)
        {
            log.add(line);
        }

        @Override
        public void post(final Runnable task)
        {
            postAt(now, task);
        }

        @Override
        public void postAt(final long atMs, final Runnable task)
        {
            final long id = sequence++;
            tasks.put(id, task);
            order.add(new long[]{Math.max(atMs, now), id});
        }

        @Override
        public void submit(final Runnable task)
        {
            inFlightNow++;
            mostInFlight = Math.max(mostInFlight, inFlightNow);
            if (hold)
            {
                held.add(task);
            }
            else
            {
                task.run();
            }
        }
    }

    private static final long S = WakePlan.SECOND;
    private static final long M = WakePlan.MINUTE;
    private static final long H = WakePlan.HOUR;

    @Test
    public void a_text_that_waits_wakes_its_contact_by_the_slots_of_the_contract()
    {
        final Bed bed = new Bed();
        bed.contact("A", false, T0);
        bed.service.poke();
        bed.runUntil(T0 + 7 * H);
        assertEquals(java.util.Arrays.asList("0.3 A", "120.0 A", "300.0 A", "720.0 A", "1800.0 A", "3600.0 A",
                                             "7200.0 A", "14400.0 A", "21600.0 A"), bed.sent);
    }

    @Test
    public void no_answer_tries_the_same_slot_again_in_1_min_then_2_and_not_sooner()
    {
        final Bed bed = new Bed();
        bed.answers.addAll(java.util.Arrays.asList(-1, -1, 200));
        bed.contact("A", false, T0);
        bed.service.poke();
        bed.runUntil(T0 + 180 * S);
        assertEquals(java.util.Arrays.asList("0.3 A", "60.3 A"), bed.sent);
        bed.runUntil(T0 + 181 * S);
        assertEquals(java.util.Arrays.asList("0.3 A", "60.3 A", "180.3 A"), bed.sent);
    }

    @Test
    public void a_relay_out_of_reach_for_hours_is_asked_ever_less_often_and_at_least_every_2_h()
    {
        // W7: blocked where the user is: no answer, ever. 1, 2, 4 ... 64 min, then 2 h, never more often.
        final Bed bed = new Bed();
        for (int i = 0; i < 40; i++)
        {
            bed.answers.add(-1);
        }
        bed.contact("A", false, T0);
        bed.service.poke();
        bed.runUntil(T0 + 10 * H);
        assertEquals(java.util.Arrays.asList("0.3 A", "60.3 A", "180.3 A", "420.3 A", "900.3 A", "1860.3 A",
                                             "3780.3 A", "7620.3 A", "14820.3 A", "22020.3 A", "29220.3 A"),
                     bed.sent);
    }

    @Test
    public void a_404_makes_the_address_dead_until_a_new_packet_181()
    {
        final Bed bed = new Bed();
        bed.answers.add(404);
        bed.contact("A", false, T0);
        bed.service.poke();
        bed.runUntil(T0 + 30 * M);
        assertEquals(java.util.Collections.singletonList("0.3 A"), bed.sent);
        assertTrue(bed.book.isDead("A"));
        assertFalse("the words of a wait say no signal goes", bed.service.canWake("A", address("A")));
        assertEquals(1, bed.log.size());

        bed.service.addressCame("A", false);
        bed.runUntil(T0 + 30 * M + 1);
        assertFalse(bed.book.isDead("A"));
        assertEquals("a new packet makes it live: the 30 min slot goes", 2, bed.sent.size());
    }

    @Test
    public void a_401_holds_every_wake_of_the_profile_and_the_log_says_it_once()
    {
        final Bed bed = new Bed();
        bed.answers.addAll(java.util.Arrays.asList(401, 401));
        bed.contact("A", false, T0);
        bed.contact("B", false, T0);
        bed.service.poke();
        bed.runUntil(T0 + 59 * S);
        assertEquals("B waits too", java.util.Collections.singletonList("0.3 A"), bed.sent);
        bed.runUntil(T0 + 70 * S);
        assertEquals("1 min after the first refusal, A again", java.util.Arrays.asList("0.3 A", "60.3 A"), bed.sent);
        bed.runUntil(T0 + 200 * S);
        assertEquals("2 min after the second: both, a second apart",
                     java.util.Arrays.asList("0.3 A", "60.3 A", "180.3 A", "181.3 B"), bed.sent);
        assertEquals("the log says it once", 1, bed.log.size());
    }

    @Test
    public void at_most_two_wakes_fly_and_one_starts_a_second()
    {
        final Bed bed = new Bed();
        bed.hold = true;
        for (final String key : new String[]{"A", "B", "C", "D"})
        {
            bed.contact(key, false, T0);
        }
        bed.service.poke();
        bed.runUntil(T0 + 10 * S);
        assertEquals("two in flight, the second a second later", 2, bed.held.size());
        bed.release();
        bed.runUntil(T0 + 20 * S);
        bed.release();
        bed.runUntil(T0 + 30 * S);
        bed.release();
        assertEquals(java.util.Arrays.asList("10.0 A", "10.0 B", "20.0 C", "20.0 D"), bed.sent);
        assertEquals(2, bed.mostInFlight);
    }

    @Test
    public void after_an_update_texts_that_wait_get_one_wake_per_contact_paced_and_no_volley()
    {
        // Thirty contacts with texts of three days that still wait, three of 20 min: what 0.2.111 left in its loops'
        // sent_push is not read. A start: one wake each, for the last slot their newest text reached (W9), a second
        // apart and two in flight at most; then the old ones are done, and the young ones go on at their 30 min slot.
        final Bed bed = new Bed();
        for (int i = 0; i < 30; i++)
        {
            bed.contact(String.format("O%02d", i), false, T0 - 3 * WakePlan.DAY);
        }
        for (final String key : new String[]{"Y1", "Y2", "Y3"})
        {
            bed.contact(key, false, T0 - 20 * M);
        }
        bed.service.restart();
        bed.runUntil(T0 + 9 * M);
        assertEquals("one wake per contact", 33, bed.sent.size());
        final Map<String, Integer> perContact = new HashMap<>();
        double last = -1;
        for (final String wake : bed.sent)
        {
            final double at = Double.parseDouble(wake.split(" ")[0]);
            assertTrue("a second apart: " + bed.sent, (last < 0) || (at - last >= 1.0));
            last = at;
            perContact.merge(wake.split(" ")[1], 1, Integer::sum);
        }
        for (final int count : perContact.values())
        {
            assertEquals(1, count);
        }
        assertTrue(bed.mostInFlight <= 2);
        bed.runUntil(T0 + 7 * H);
        int young = 0;
        for (final String wake : bed.sent.subList(33, bed.sent.size()))
        {
            assertTrue("the old ones are done: " + wake, wake.split(" ")[1].startsWith("Y"));
            young++;
        }
        assertEquals("the young ones: 30 min, 1, 2, 4 and 6 h", 15, young);
    }

    @Test
    public void wait_and_call_wakes_by_the_slots_and_ends_with_the_wait()
    {
        final Bed bed = new Bed();
        bed.contact("A", false, 0L);
        bed.service.startCall("A");
        bed.runUntil(T0 + 50 * S);
        bed.service.stopCall("A");
        bed.runUntil(T0 + 10 * M);
        assertEquals(java.util.Arrays.asList("0.0 A", "45.0 A"), bed.sent);
    }

    @Test
    public void a_text_s_wake_shows_the_text_and_wait_and_call_s_shows_the_call()
    {
        // The preview of the newest thing that waits (docs/PUSH_PREVIEWS.md): a text, or Wait and call's call (W10).
        final Bed bed = new Bed();
        bed.contact("A", false, T0 - 10 * M);
        bed.service.startCall("A");
        bed.runUntil(T0 + 10 * S);
        assertEquals(java.util.Collections.singletonList("0.0 A"), bed.sent);
        assertTrue("the call's wake shows no text: " + bed.previews, bed.previews.isEmpty());
        assertEquals("it shows the call: " + bed.calls, 1, bed.calls.size());

        // A text after the call: its slots start again; W5 uses the first, the 45 s one shows it.
        bed.contact("A", false, T0 + 20 * S);
        bed.runUntil(T0 + 20 * S);
        bed.service.poke();
        bed.runUntil(T0 + 70 * S);
        assertEquals(java.util.Arrays.asList("0.0 A", "65.0 A"), bed.sent);
        assertEquals(java.util.Collections.singletonList("A@20.0"), bed.previews);
        assertEquals(1, bed.calls.size());
    }

    @Test
    public void every_wake_of_one_wait_and_call_carries_the_call_under_one_event_id()
    {
        // KHANDAQ (NOT-03, docs/PUSH_PREVIEWS.md, A call): the relay shows the first and lets the others through
        // silent; a new wait is a new call.
        final Bed bed = new Bed();
        bed.contact("A", false, 0L);
        bed.service.startCall("A");
        bed.runUntil(T0 + 3 * M);
        assertEquals(java.util.Arrays.asList("0.0 A", "45.0 A", "120.0 A"), bed.sent);
        assertEquals(3, bed.calls.size());
        final String first = bed.calls.get(0);
        assertTrue(first, first.matches("A [0-9a-f]{32}"));
        assertEquals(java.util.Arrays.asList(first, first, first), bed.calls);
        bed.service.stopCall("A");
        bed.runUntil(T0 + 4 * M);
        bed.service.startCall("A");
        bed.runUntil(T0 + 4 * M + S);
        assertEquals(4, bed.calls.size());
        assertNotEquals(first, bed.calls.get(3));
    }

    @Test
    public void a_call_to_someone_online_wakes_their_phone_once_with_a_call_of_its_own()
    {
        // KHANDAQ (NOT-03, docs/WAKE.md W10): their being online does not hold it; W3, W7 and W8 do.
        final Bed bed = new Bed();
        bed.contact("A", true, 0L);
        bed.service.wakeForCall("A");
        bed.runUntil(T0 + S);
        assertEquals(java.util.Collections.singletonList("0.0 A"), bed.sent);
        assertEquals(1, bed.calls.size());
        assertTrue(bed.calls.get(0), bed.calls.get(0).matches("A [0-9a-f]{32}"));
        // Nothing waits for them: no slot follows.
        bed.runUntil(T0 + H);
        assertEquals(1, bed.sent.size());
        // The next call is a call of its own.
        bed.answers.add(429);
        bed.service.wakeForCall("A");
        bed.runUntil(T0 + H + S);
        assertEquals(2, bed.calls.size());
        assertNotEquals(bed.calls.get(0), bed.calls.get(1));
        // A 429 holds the address for a minute: a call meanwhile wakes nobody, one after it does.
        bed.service.wakeForCall("A");
        bed.runUntil(T0 + H + 30 * S);
        assertEquals(2, bed.sent.size());
        bed.runUntil(T0 + H + 2 * M);
        bed.service.wakeForCall("A");
        bed.runUntil(T0 + H + 2 * M + S);
        assertEquals(3, bed.sent.size());
        // Our node offline, or no address: nobody.
        bed.node = false;
        bed.service.wakeForCall("A");
        bed.runUntil(T0 + H + 3 * M);
        bed.node = true;
        bed.service.wakeForCall("B");
        bed.service.wakeForCall(null);
        bed.runUntil(T0 + H + 4 * M);
        assertEquals(3, bed.sent.size());
    }

    @Test
    public void a_file_s_one_wake_counts_as_it_starts_and_an_ask_while_it_waits_joins_it()
    {
        final Bed bed = new Bed();
        final int[] going = new int[1];
        bed.contact("F", false, 0L);
        bed.node = false;
        bed.service.wakeOnce("F", null, () -> going[0]++);
        bed.runUntil(T0 + 4 * S);
        assertTrue("our node offline: dropped, not counted, the pass asks again", bed.sent.isEmpty());
        assertEquals(0, going[0]);

        // Two wakes of the plan fly: the file's waits for W8, and the pass's next ask joins it.
        bed.node = true;
        bed.hold = true;
        bed.contact("A", false, T0 + 4 * S);
        bed.contact("B", false, T0 + 4 * S);
        bed.service.poke();
        bed.runUntil(T0 + 6 * S);
        assertEquals(2, bed.held.size());
        bed.service.wakeOnce("F", null, () -> going[0]++);
        bed.runUntil(T0 + 8 * S);
        bed.service.wakeOnce("F", null, () -> going[0]++);
        bed.runUntil(T0 + 12 * S);
        assertEquals("not counted while it waits", 0, going[0]);
        bed.release();
        bed.runUntil(T0 + 14 * S);
        assertEquals("both asks counted as the one wake starts", 2, going[0]);
        bed.release();
        bed.runUntil(T0 + 60 * S);
        int files = 0;
        for (final String wake : bed.sent)
        {
            files += wake.endsWith(" F") ? 1 : 0;
        }
        assertEquals("one wake for the file: " + bed.sent, 1, files);
    }

    @Test
    public void a_wake_outside_the_plan_goes_once_and_keeps_w7()
    {
        final Bed bed = new Bed();
        bed.answers.add(429);
        bed.contact("A", false, 0L);
        bed.service.wakeOnce("A", null);
        bed.runUntil(T0 + 10 * S);
        bed.service.wakeOnce("A", null);
        bed.runUntil(T0 + 20 * S);
        assertEquals("429: the second goes not within the minute", java.util.Collections.singletonList("0.0 A"),
                     bed.sent);
        bed.runUntil(T0 + 2 * M);
        bed.service.wakeOnce("A", null);
        bed.runUntil(T0 + 2 * M + 1);
        assertEquals(2, bed.sent.size());
    }

    @Test
    public void an_online_contact_or_our_node_offline_wakes_nobody_and_a_delivered_text_ends_it()
    {
        final Bed bed = new Bed();
        bed.contact("A", true, T0);
        bed.node = false;
        bed.contact("B", false, T0);
        bed.service.poke();
        bed.runUntil(T0 + 10 * M);
        assertTrue(bed.sent.isEmpty());

        bed.node = true;
        bed.service.poke();
        bed.runUntil(T0 + 10 * M + 1 * S);
        assertEquals("B only, for its 5 min slot", java.util.Collections.singletonList("600.3 B"), bed.sent);
        bed.gone("B");
        bed.service.poke();
        bed.runUntil(T0 + 7 * H);
        assertEquals(1, bed.sent.size());
    }

    @Test
    public void the_words_of_a_wait_say_a_signal_goes_to_a_live_address_of_the_contract_younger_than_180_days()
    {
        final Bed bed = new Bed();
        assertTrue("an address the book has not seen yet", bed.service.canWake("A", address("A")));
        assertFalse(bed.service.canWake("A", "https://tox.zoff.xyz/toxfcm/fcm.php?id=fcm-token-value-12"));
        bed.book.addressCame("A", true, T0);
        bed.now = T0 + 180 * WakePlan.DAY - 1;
        assertTrue(bed.service.canWake("A", address("A")));
        bed.now = T0 + 180 * WakePlan.DAY;
        assertFalse(bed.service.canWake("A", address("A")));
        bed.push = false;
        bed.book.addressCame("A", true, bed.now);
        assertFalse("the push service off", bed.service.canWake("A", address("A")));
    }

    @Test
    public void a_null_key_of_no_contact_breaks_nothing()
    {
        final Bed bed = new Bed();
        bed.service.startCall(null);
        bed.service.wakeOnce(null, null, () -> { throw new AssertionError("no wake for no contact"); });
        bed.service.addressCame(null, true);
        bed.service.stopCall(null);
        bed.service.forget(null);
        bed.contact("A", false, T0);
        bed.service.poke();
        bed.runUntil(T0 + 10 * S);
        assertEquals(java.util.Collections.singletonList("0.3 A"), bed.sent);
    }

    @Test
    public void the_requests_of_before_a_restart_keep_their_places_in_w8_until_they_come_back()
    {
        final Bed bed = new Bed();
        bed.hold = true;
        bed.contact("A", false, T0);
        bed.contact("B", false, T0);
        bed.service.poke();
        bed.runUntil(T0 + 5 * S);
        assertEquals(2, bed.held.size());
        bed.service.restart();
        bed.runUntil(T0 + 10 * S);
        assertEquals("the two of before still fly: nothing new starts", 2, bed.held.size());
        bed.release();
        bed.runUntil(T0 + 20 * S);
        assertEquals("they came back: both go again, the plan's memory gone", 2, bed.held.size());
        bed.release();
        bed.runUntil(T0 + 21 * S);
        assertEquals(java.util.Arrays.asList("10.0 A", "10.0 B", "20.0 A", "20.0 B"), bed.sent);
        assertTrue(bed.mostInFlight <= 2);
    }

    @Test
    public void a_restart_forgets_the_wakes_in_flight()
    {
        final Bed bed = new Bed();
        bed.hold = true;
        bed.contact("A", false, T0);
        bed.service.poke();
        bed.runUntil(T0 + 1 * S);
        bed.service.restart();
        bed.runUntil(T0 + 2 * S);
        assertEquals("the plan sends again after the start, as its memory went", 2, bed.held.size());
        bed.release();
        bed.runUntil(T0 + 3 * S);
        assertEquals(2, bed.sent.size());
    }
}
