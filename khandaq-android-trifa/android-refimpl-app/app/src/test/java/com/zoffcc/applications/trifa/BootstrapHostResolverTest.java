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
    public void a_name_that_found_nothing_is_asked_again_after_a_minute_and_a_found_one_after_half_an_hour()
    {
        final BootstrapHostResolver resolver = new BootstrapHostResolver(Runnable::run);
        final AtomicInteger lookups = new AtomicInteger();
        final List<List<String>> answers = Arrays.asList(Collections.<String>emptyList(),
                                                         Collections.singletonList("198.51.100.8"),
                                                         Collections.<String>emptyList());
        final BootstrapHostResolver.Lookup lookup = host -> answers.get(lookups.getAndIncrement());

        assertTrue(resolver.addresses("relay.example.org", lookup, 0L).isEmpty());
        assertTrue(resolver.addresses("relay.example.org", lookup, BootstrapHostResolver.RETRY_MS - 1).isEmpty());
        assertEquals(1, lookups.get());
        final long found = BootstrapHostResolver.RETRY_MS;
        assertEquals(Collections.singletonList("198.51.100.8"), resolver.addresses("relay.example.org", lookup, found));
        assertEquals(2, lookups.get());
        resolver.addresses("relay.example.org", lookup, found + BootstrapHostResolver.FRESH_MS - 1);
        assertEquals(2, lookups.get());
        // The refresh finds nothing (no network, say): the addresses found before stay.
        assertEquals(Collections.singletonList("198.51.100.8"),
                     resolver.addresses("relay.example.org", lookup, found + BootstrapHostResolver.FRESH_MS));
        assertEquals(3, lookups.get());
    }

    @Test
    public void a_lookup_that_throws_finds_nothing_and_is_asked_again_later()
    {
        final BootstrapHostResolver resolver = new BootstrapHostResolver(Runnable::run);
        final AtomicInteger lookups = new AtomicInteger();
        final BootstrapHostResolver.Lookup lookup = host -> {
            lookups.incrementAndGet();
            throw new java.net.UnknownHostException(host);
        };
        assertTrue(resolver.addresses("gone.example.org", lookup, 0L).isEmpty());
        assertTrue(resolver.addresses("gone.example.org", lookup, BootstrapHostResolver.RETRY_MS).isEmpty());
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
        assertTrue(resolver.addresses("odd.example.org", lookup, BootstrapHostResolver.RETRY_MS - 1).isEmpty());
        assertTrue(later.queued.isEmpty());
        // Asked again in its time, as after any lookup that found nothing.
        assertTrue(resolver.addresses("odd.example.org", lookup, BootstrapHostResolver.RETRY_MS).isEmpty());
        assertEquals(1, later.queued.size());
        later.runAll();
        assertEquals(Collections.singletonList("198.51.100.12"),
                     resolver.addresses("odd.example.org", lookup, BootstrapHostResolver.RETRY_MS + 1));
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
