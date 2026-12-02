package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (power, task 10, P2): whether we left a group and whether it is active, from memory while GroupDB has not
 * been written since the row was read.
 */
public class GroupStateCacheTest
{
    private static final String GROUP = "AB12CD34";
    private final Object db = new Object();
    private final AtomicInteger reads = new AtomicInteger();

    private GroupStateCache.Loader row(final boolean weLeft, final boolean active)
    {
        return key -> {
            reads.incrementAndGet();
            return new GroupStateCache.State(weLeft, active);
        };
    }

    @Test
    public void a_second_ask_without_a_write_does_not_read_the_table() throws Exception
    {
        final GroupStateCache cache = new GroupStateCache();
        final GroupStateCache.State first = cache.get(db, 7L, GROUP, row(false, true));
        final GroupStateCache.State second = cache.get(db, 7L, GROUP, row(true, false));
        assertEquals(1, reads.get());
        assertSame(first, second);
        assertTrue(second.active);
        assertFalse(second.weLeft);
    }

    @Test
    public void any_write_of_the_table_reads_the_row_again() throws Exception
    {
        final GroupStateCache cache = new GroupStateCache();
        cache.get(db, 7L, GROUP, row(false, true));
        final GroupStateCache.State after = cache.get(db, 8L, GROUP, row(true, false));
        assertEquals(2, reads.get());
        assertTrue(after.weLeft);
        assertFalse(after.active);
    }

    @Test
    public void another_database_reads_the_row_again() throws Exception
    {
        final GroupStateCache cache = new GroupStateCache();
        cache.get(db, 7L, GROUP, row(false, true));
        final GroupStateCache.State other = cache.get(new Object(), 7L, GROUP, row(true, true));
        assertEquals(2, reads.get());
        assertTrue(other.weLeft);
    }

    @Test
    public void a_write_during_the_read_leaves_a_stale_entry_not_a_current_one() throws Exception
    {
        final GroupStateCache cache = new GroupStateCache();
        final AtomicLong writes = new AtomicLong(7L);
        // The caller takes the count first; a write lands while the row is read.
        cache.get(db, writes.get(), GROUP, key -> {
            reads.incrementAndGet();
            writes.incrementAndGet();
            return new GroupStateCache.State(false, true);
        });
        final GroupStateCache.State next = cache.get(db, writes.get(), GROUP, row(true, false));
        assertEquals(2, reads.get());
        assertTrue(next.weLeft);
    }

    @Test
    public void no_row_is_neither_left_nor_active_and_is_kept_too() throws Exception
    {
        final GroupStateCache cache = new GroupStateCache();
        final GroupStateCache.State none = cache.get(db, 1L, GROUP, key -> {
            reads.incrementAndGet();
            return null;
        });
        assertSame(GroupStateCache.State.NO_ROW, none);
        assertFalse(none.weLeft);
        assertFalse(none.active);
        assertSame(none, cache.get(db, 1L, GROUP, row(true, true)));
        assertEquals(1, reads.get());
    }

    /** KHANDAQ (inbox #105): the group's numbers ask who can join it at every read of its members. */
    @Test
    public void the_privacy_is_answered_from_memory_too_and_unknown_without_a_row() throws Exception
    {
        final GroupStateCache cache = new GroupStateCache();
        final GroupStateCache.Loader stored = key -> {
            reads.incrementAndGet();
            return new GroupStateCache.State(false, true, AirGroupModel.PRIVACY_PRIVATE);
        };
        assertEquals(AirGroupModel.PRIVACY_PRIVATE, cache.get(db, 7L, GROUP, stored).privacy);
        assertEquals(AirGroupModel.PRIVACY_PRIVATE, cache.get(db, 7L, GROUP, stored).privacy);
        assertEquals(1, reads.get());
        assertEquals(AirGroupModel.PRIVACY_UNKNOWN, cache.get(db, 7L, "other", key -> null).privacy);
    }

    @Test
    public void a_failed_read_keeps_nothing_and_the_caller_sees_it() throws Exception
    {
        final GroupStateCache cache = new GroupStateCache();
        try
        {
            cache.get(db, 1L, GROUP, key -> {
                throw new IllegalStateException("database closed");
            });
            fail("the failure must reach the caller");
        }
        catch (IllegalStateException expected)
        {
            assertEquals("database closed", expected.getMessage());
        }
        assertEquals(0, cache.size());
        assertTrue(cache.get(db, 1L, GROUP, row(false, true)).active);
        assertEquals(1, reads.get());
    }

    @Test
    public void the_id_is_one_entry_in_any_case_and_the_loader_gets_it_in_lower_case() throws Exception
    {
        final GroupStateCache cache = new GroupStateCache();
        final String[] asked = new String[1];
        cache.get(db, 1L, "AbCdEf", key -> {
            asked[0] = key;
            reads.incrementAndGet();
            return new GroupStateCache.State(false, true);
        });
        cache.get(db, 1L, "abcdef", row(true, false));
        cache.get(db, 1L, "ABCDEF", row(true, false));
        assertEquals("abcdef", asked[0]);
        assertEquals(1, reads.get());
        assertEquals(1, cache.size());
    }

    @Test
    public void a_null_id_fails_as_the_query_did() throws Exception
    {
        final GroupStateCache cache = new GroupStateCache();
        try
        {
            cache.get(db, 1L, null, row(false, true));
            fail("a null id must fail");
        }
        catch (NullPointerException expected)
        {
            assertEquals(0, reads.get());
        }
    }

    @Test
    public void ids_nobody_has_cannot_grow_it_without_bound() throws Exception
    {
        final GroupStateCache cache = new GroupStateCache();
        for (int i = 0; i < GroupStateCache.MAX_ENTRIES * 3; i++)
        {
            cache.get(db, 1L, "id" + i, row(false, false));
        }
        assertTrue(cache.size() <= GroupStateCache.MAX_ENTRIES);
    }
}
