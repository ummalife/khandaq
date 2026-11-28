package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (RU 2026-11, docs/NETWORK.md rule 8): a bootstrap node given by name is looked up on the resolver's own
 * executor; the pass that asks never waits, and takes the addresses once a lookup found them.
 */
public class BootstrapHostResolverTest
{
    /** An executor that runs nothing until the test says so: a pass must not wait for a lookup. */
    private static final class Later implements Executor
    {
        final Queue<Runnable> queued = new ArrayDeque<>();

        @Override
        public void execute(final Runnable command)
        {
            queued.add(command);
        }

        void runAll()
        {
            while (!queued.isEmpty())
            {
                queued.poll().run();
            }
        }
    }

    @Test
    public void a_literal_is_used_as_it_is_and_never_looked_up()
    {
        final AtomicInteger lookups = new AtomicInteger();
        final BootstrapHostResolver resolver = new BootstrapHostResolver(Runnable::run);
        final BootstrapHostResolver.Lookup lookup = host -> {
            lookups.incrementAndGet();
            return Collections.singletonList("192.0.2.1");
        };
        assertEquals(Collections.singletonList("95.181.230.108"), resolver.addresses(" 95.181.230.108 ", lookup, 0L));
        assertEquals(Collections.singletonList("2a03:c980:db:5d::"),
                     resolver.addresses("[2A03:C980:DB:5D:0:0:0:0]", lookup, 0L));
        assertEquals(0, lookups.get());
    }

    @Test
    public void a_name_is_looked_up_off_the_calling_thread_and_used_by_a_later_pass()
    {
        final Later later = new Later();
        final BootstrapHostResolver resolver = new BootstrapHostResolver(later);
        final AtomicInteger lookups = new AtomicInteger();
        final BootstrapHostResolver.Lookup lookup = host -> {
            lookups.incrementAndGet();
            assertEquals("tox.example.org", host);
            return Arrays.asList("198.51.100.7", "2001:DB8::7", "not an address", "198.51.100.7");
        };

        assertTrue(resolver.addresses("Tox.Example.org", lookup, 0L).isEmpty());
        assertEquals(1, later.queued.size());
        // Asked again while the lookup is out: no second lookup.
        assertTrue(resolver.addresses("tox.example.org", lookup, 1L).isEmpty());
        assertEquals(1, later.queued.size());

        later.runAll();
        assertEquals(Arrays.asList("198.51.100.7", "2001:db8::7"), resolver.addresses("tox.example.org", lookup, 2L));
        assertEquals(1, lookups.get());
    }

    @Test
    public void a_name_that_found_nothing_is_asked_again_at_the_next_pass_and_a_found_one_after_half_an_hour()
    {
        final BootstrapHostResolver resolver = new BootstrapHostResolver(Runnable::run);
        final AtomicInteger lookups = new AtomicInteger();
        final List<List<String>> answers = Arrays.asList(Collections.<String>emptyList(),
                                                         Collections.singletonList("198.51.100.8"),
                                                         Collections.<String>emptyList(),
                                                         Collections.singletonList("198.51.100.18"));
        final BootstrapHostResolver.Lookup lookup = host -> answers.get(lookups.getAndIncrement());

        // Rule 8: a lookup that found nothing is not kept; the next pass, a second later, asks again.
        assertTrue(resolver.addresses("relay.example.org", lookup, 0L).isEmpty());
        final long found = 1_000L;
        assertEquals(Collections.singletonList("198.51.100.8"), resolver.addresses("relay.example.org", lookup, found));
        assertEquals(2, lookups.get());
        resolver.addresses("relay.example.org", lookup, found + BootstrapHostResolver.FRESH_MS - 1);
        assertEquals(2, lookups.get());
        // The refresh finds nothing (no network, say): the addresses found before stay, and the next pass asks again.
        final long refresh = found + BootstrapHostResolver.FRESH_MS;
        assertEquals(Collections.singletonList("198.51.100.8"),
                     resolver.addresses("relay.example.org", lookup, refresh));
        assertEquals(3, lookups.get());
        assertEquals(Collections.singletonList("198.51.100.18"),
                     resolver.addresses("relay.example.org", lookup, refresh + 1));
        assertEquals(4, lookups.get());
        // Found again, they are fresh for half an hour from then.
        resolver.addresses("relay.example.org", lookup, refresh + BootstrapHostResolver.FRESH_MS);
        assertEquals(4, lookups.get());
    }

    @Test
    public void a_lookup_that_throws_finds_nothing_and_is_asked_again_at_the_next_pass()
    {
        final BootstrapHostResolver resolver = new BootstrapHostResolver(Runnable::run);
        final AtomicInteger lookups = new AtomicInteger();
        final BootstrapHostResolver.Lookup lookup = host -> {
            lookups.incrementAndGet();
            throw new java.net.UnknownHostException(host);
        };
        assertTrue(resolver.addresses("gone.example.org", lookup, 0L).isEmpty());
        assertTrue(resolver.addresses("gone.example.org", lookup, 1L).isEmpty());
        assertEquals(2, lookups.get());
    }

    @Test
    public void a_lookup_that_fails_with_an_error_is_not_left_pending_for_good()
    {
        final Later later = new Later();
        final BootstrapHostResolver resolver = new BootstrapHostResolver(later);
        final AtomicInteger lookups = new AtomicInteger();
        final BootstrapHostResolver.Lookup lookup = host -> {
            if (lookups.getAndIncrement() == 0)
            {
                throw new StackOverflowError("a resolver gone wrong");
            }
            return Collections.singletonList("198.51.100.12");
        };
        assertTrue(resolver.addresses("odd.example.org", lookup, 0L).isEmpty());
        // A pool's worker would die of what the task let through and the pool go on; nothing reaches the pass.
        for (final Runnable task : new ArrayDeque<>(later.queued))
        {
            later.queued.remove(task);
            try
            {
                task.run();
            }
            catch (Throwable leaked)
            {
                // what the executor's thread would have died of
            }
        }
        assertTrue(later.queued.isEmpty());
        // Asked again at the next pass, as after any lookup that found nothing.
        assertTrue(resolver.addresses("odd.example.org", lookup, 1L).isEmpty());
        assertEquals(1, later.queued.size());
        later.runAll();
        assertEquals(Collections.singletonList("198.51.100.12"), resolver.addresses("odd.example.org", lookup, 2L));
        assertEquals(2, lookups.get());
    }

    @Test
    public void another_network_forgets_every_result_and_a_lookup_still_out_finishes_into_nothing()
    {
        final Later later = new Later();
        final BootstrapHostResolver resolver = new BootstrapHostResolver(later);
        final AtomicInteger lookups = new AtomicInteger();
        final BootstrapHostResolver.Lookup lookup = host -> Collections.singletonList(
                "198.51.100." + (20 + lookups.getAndIncrement()));
        assertTrue(resolver.addresses("a.example.org", lookup, 0L).isEmpty());
        later.runAll();
        assertEquals(Collections.singletonList("198.51.100.20"), resolver.addresses("a.example.org", lookup, 1L));
        // Another name is still being looked up when the network changes.
        assertTrue(resolver.addresses("b.example.org", lookup, 1L).isEmpty());
        assertEquals(1, later.queued.size());

        resolver.forget();
        // Rule 8: what the old network's resolver answered is gone, and the next pass asks again.
        assertTrue(resolver.addresses("a.example.org", lookup, 2L).isEmpty());
        later.runAll();
        assertEquals(Collections.singletonList("198.51.100.22"), resolver.addresses("a.example.org", lookup, 3L));
        // The lookup that was out found 198.51.100.21 for nothing: the name is asked again.
        assertTrue(resolver.addresses("b.example.org", lookup, 3L).isEmpty());
        later.runAll();
        assertEquals(Collections.singletonList("198.51.100.23"), resolver.addresses("b.example.org", lookup, 4L));
    }

    @Test
    public void a_network_that_flaps_while_a_lookup_hangs_queues_no_second_one_and_its_answer_is_dropped()
    {
        final Later later = new Later();
        final BootstrapHostResolver resolver = new BootstrapHostResolver(later);
        final AtomicInteger lookups = new AtomicInteger();
        final BootstrapHostResolver.Lookup lookup = host -> Collections.singletonList(
                "198.51.100." + (40 + lookups.getAndIncrement()));
        assertTrue(resolver.addresses("slow.example.org", lookup, 0L).isEmpty());
        // Wi-Fi comes and goes every 3 s while that lookup hangs: each time the results are forgotten and a pass runs.
        for (int flap = 1; flap <= 3; flap++)
        {
            resolver.forget();
            assertTrue(resolver.addresses("slow.example.org", lookup, flap * 3_000L).isEmpty());
        }
        assertEquals("one lookup out for the name, however often it forgot", 1, later.queued.size());
        // Its answer is of a network forgotten since: dropped, and the next pass asks again.
        later.runAll();
        assertTrue(resolver.addresses("slow.example.org", lookup, 10_000L).isEmpty());
        assertEquals(1, later.queued.size());
        later.runAll();
        assertEquals(Collections.singletonList("198.51.100.41"),
                     resolver.addresses("slow.example.org", lookup, 11_000L));
        assertEquals(2, lookups.get());
    }

    @Test
    public void without_a_way_to_look_names_up_none_is_looked_up_and_what_was_found_stays()
    {
        final BootstrapHostResolver resolver = new BootstrapHostResolver(Runnable::run);
        final BootstrapHostResolver.Lookup lookup = host -> Collections.singletonList("198.51.100.9");
        assertTrue(resolver.addresses("new.example.org", null, 0L).isEmpty());
        assertEquals(Collections.singletonList("198.51.100.9"), resolver.addresses("old.example.org", lookup, 0L));
        assertEquals(Collections.singletonList("198.51.100.9"), resolver.addresses("old.example.org", null, 1L));
        assertTrue(resolver.addresses("new.example.org", null, BootstrapHostResolver.FRESH_MS).isEmpty());
    }

    @Test
    public void what_is_neither_an_address_nor_a_name_is_dropped()
    {
        final AtomicInteger lookups = new AtomicInteger();
        final BootstrapHostResolver resolver = new BootstrapHostResolver(Runnable::run);
        final BootstrapHostResolver.Lookup lookup = host -> {
            lookups.incrementAndGet();
            return Collections.singletonList("198.51.100.10");
        };
        for (final String host : new String[]{null, "", "  ", "-bad.example.org", "bad host", "a..b"})
        {
            assertTrue(String.valueOf(host), resolver.addresses(host, lookup, 0L).isEmpty());
        }
        assertEquals(0, lookups.get());
        assertFalse(resolver.addresses("ok.example.org", lookup, 0L).isEmpty());
    }

    @Test
    public void a_pass_never_sees_an_executor_that_refuses()
    {
        final BootstrapHostResolver resolver = new BootstrapHostResolver(command -> {
            throw new java.util.concurrent.RejectedExecutionException("shut down");
        });
        final BootstrapHostResolver.Lookup lookup = host -> Collections.singletonList("198.51.100.11");
        assertTrue(resolver.addresses("x.example.org", lookup, 0L).isEmpty());
        assertTrue(resolver.addresses("x.example.org", lookup, 1L).isEmpty());
    }
}
