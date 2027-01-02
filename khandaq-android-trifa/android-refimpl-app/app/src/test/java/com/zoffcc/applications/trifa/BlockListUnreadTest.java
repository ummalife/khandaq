package com.zoffcc.applications.trifa;

import android.app.Application;

import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.TRIFADatabaseGlobalsNew;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): the keys blocked on this device (AirBlockList) when their read does not go
 * through. It is not taken for an empty list: nothing is written over it; Block and Unblock of the person read it again
 * at once and are refused while it still does not read; an unblock that follows an add waits for it; a request or an
 * offer that comes meanwhile waits unseen and is judged once the list reads, and never in another profile. A read not
 * asked for by the person waits out a pause after a read that failed. A value this version cannot read stays as it is
 * until a change is written, which sets it aside under a key of its own first.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class BlockListUnreadTest
{
    private static final String A = "A1".repeat(32);
    private static final String B = "B2".repeat(32);
    private static final long T = 1_797_156_000_000L;

    private InMemoryOrma db;
    private long pauseWas;

    @Before
    public void setUp()
    {
        pauseWas = HelperGeneric.g_opts_unread_pause_ms;
        // No pause, so that no read here waits on the clock; the pause has a test of its own.
        HelperGeneric.g_opts_unread_pause_ms = 0L;
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
    }

    @After
    public void tearDown() throws Exception
    {
        db.globalsReadsFail = false;
        db.failingGlobals.clear();
        AirBlockList.awaitWritesForTest();
        TrifaToxService.orma = null;
        HelperGeneric.g_opts_unread_pause_ms = pauseWas;
    }

    private static String list(final String... keys)
    {
        final List<AirBlockList.Entry> entries = new ArrayList<>();
        for (final String key : keys)
        {
            entries.add(new AirBlockList.Entry(key, T));
        }
        return AirBlockList.encode(entries);
    }

    /** The rows of the globals table as the database keeps them, past the switch that fails reads. */
    private String row(final String key)
    {
        for (final TRIFADatabaseGlobalsNew row : db.globals.all())
        {
            if (key.equals(row.key))
            {
                return row.value;
            }
        }
        return null;
    }

    private List<String> keptAside()
    {
        final List<String> kept = new ArrayList<>();
        for (final TRIFADatabaseGlobalsNew row : db.globals.all())
        {
            if (row.key.startsWith(AirBlockList.OPTS_KEY + "~kept-"))
            {
                assertTrue(row.key, row.key.matches("air_blocked_keys~kept-\\d+"));
                kept.add(row.value);
            }
        }
        return kept;
    }

    private static void awaitTrue(final String what, final BooleanSupplier check) throws InterruptedException
    {
        final long end = System.nanoTime() + 10_000_000_000L;
        while (!check.getAsBoolean())
        {
            if (System.nanoTime() > end)
            {
                fail(what);
            }
            Thread.sleep(10L);
        }
    }

    @Test
    public void a_list_that_did_not_read_is_not_written_over_and_the_person_s_block_is_refused() throws Exception
    {
        HelperGeneric.set_g_opts(AirBlockList.OPTS_KEY, list(A));
        db.failingGlobals.add(AirBlockList.OPTS_KEY);
        assertFalse("not blocked while the list does not read", AirBlockList.isBlocked(A));
        assertFalse("Block is refused: nothing is blocked, nothing is written", AirBlockList.block(B, T));
        assertEquals(AirBlockList.Unblocked.NOT_READ, AirBlockList.unblockByThePerson(A));
        AirBlockList.awaitWritesForTest();
        assertEquals("the list stays as it was", list(A), row(AirBlockList.OPTS_KEY));

        db.failingGlobals.clear();
        assertTrue("the list reads again", AirBlockList.isBlocked(A));
        assertTrue(AirBlockList.block(B, T));
        AirBlockList.awaitWritesForTest();
        assertEquals(list(A, B), row(AirBlockList.OPTS_KEY));
        assertEquals(AirBlockList.Unblocked.TAKEN_OFF, AirBlockList.unblockByThePerson(A));
        assertEquals(AirBlockList.Unblocked.NOT_LISTED, AirBlockList.unblockByThePerson(A));
        AirBlockList.awaitWritesForTest();
        assertEquals(list(B), row(AirBlockList.OPTS_KEY));
    }

    @Test
    public void the_person_s_change_reads_again_at_once_and_a_badge_waits_out_the_pause() throws Exception
    {
        HelperGeneric.g_opts_unread_pause_ms = 600_000L;
        HelperGeneric.set_g_opts(AirBlockList.OPTS_KEY, list(A));
        db.failingGlobals.add(AirBlockList.OPTS_KEY);
        assertFalse(AirBlockList.isBlocked(A));
        db.failingGlobals.clear();
        assertFalse("within the pause a row or a badge makes no read", AirBlockList.isBlocked(A));
        assertEquals("the person's Unblock reads at once", AirBlockList.Unblocked.NOT_LISTED,
                     AirBlockList.unblockByThePerson(B));
        assertTrue("and what it read is the list", AirBlockList.isBlocked(A));
        assertEquals(Collections.singletonList(A), keys(AirBlockList.snapshotOrFail()));
    }

    private static List<String> keys(final List<AirBlockList.Entry> entries)
    {
        final List<String> keys = new ArrayList<>();
        for (final AirBlockList.Entry entry : entries)
        {
            keys.add(entry.publicKey);
        }
        return keys;
    }

    @Test
    public void a_request_or_an_offer_waits_unseen_and_is_judged_once_the_list_reads() throws Exception
    {
        HelperGeneric.set_g_opts(AirBlockList.OPTS_KEY, list(A));
        db.failingGlobals.add(AirBlockList.OPTS_KEY);
        final List<String> judged = Collections.synchronizedList(new ArrayList<>());
        assertTrue("a request of A waits", AirBlockList.holdsUntilRead(
                () -> judged.add(AirBlockList.isBlocked(A) ? "A dropped" : "A shown")));
        assertTrue("an offer of B waits", AirBlockList.holdsUntilRead(
                () -> judged.add(AirBlockList.isBlocked(B) ? "B dropped" : "B shown")));
        AirBlockList.awaitWritesForTest();
        assertTrue("nothing is judged while the list does not read", judged.isEmpty());

        db.failingGlobals.clear();
        awaitTrue("both judged once the list reads", () -> judged.size() == 2);
        assertEquals("[A dropped, B shown]", judged.toString());
        assertFalse("the list reads: what comes now is judged at once", AirBlockList.holdsUntilRead(
                () -> judged.add("again")));
        AirBlockList.awaitWritesForTest();
        assertEquals(2, judged.size());
    }

    @Test
    public void what_waits_for_the_list_of_one_profile_is_never_judged_in_another() throws Exception
    {
        db.failingGlobals.add(AirBlockList.OPTS_KEY);
        final List<String> judged = Collections.synchronizedList(new ArrayList<>());
        assertTrue("it waits", AirBlockList.holdsUntilRead(() -> judged.add("of the profile before")));

        final InMemoryOrma other = new InMemoryOrma();
        TrifaToxService.orma = other;
        assertFalse("the other profile's list reads", AirBlockList.isBlocked(A));
        AirBlockList.awaitWritesForTest();
        AirBlockList.awaitWritesForTest();
        assertTrue(judged.toString(), judged.isEmpty());
        db = other;
    }

    @Test
    public void an_unblock_that_follows_an_add_waits_for_the_list_and_is_made_once_it_reads() throws Exception
    {
        HelperGeneric.set_g_opts(AirBlockList.OPTS_KEY, list(A, B));
        db.failingGlobals.add(AirBlockList.OPTS_KEY);
        assertFalse("not taken off now", AirBlockList.unblock(A));
        AirBlockList.awaitWritesForTest();
        assertEquals(list(A, B), row(AirBlockList.OPTS_KEY));

        db.failingGlobals.clear();
        awaitTrue("taken off once the list reads", () -> list(B).equals(row(AirBlockList.OPTS_KEY)));
        assertFalse(AirBlockList.isBlocked(A));
        assertTrue(AirBlockList.isBlocked(B));
    }

    @Test
    public void a_value_this_version_cannot_read_stays_until_a_change_which_sets_it_aside_first() throws Exception
    {
        final String unreadable = "{\"a list of a later version\": [";
        HelperGeneric.set_g_opts(AirBlockList.OPTS_KEY, unreadable);
        assertFalse("it blocks nothing", AirBlockList.isBlocked(A));
        AirBlockList.awaitWritesForTest();
        assertEquals("nothing is written at the read", unreadable, row(AirBlockList.OPTS_KEY));
        assertTrue(keptAside().isEmpty());

        assertTrue(AirBlockList.block(A, T));
        AirBlockList.awaitWritesForTest();
        assertEquals(list(A), row(AirBlockList.OPTS_KEY));
        assertEquals(Collections.singletonList(unreadable), keptAside());

        assertTrue(AirBlockList.block(B, T));
        AirBlockList.awaitWritesForTest();
        assertEquals(list(A, B), row(AirBlockList.OPTS_KEY));
        assertEquals("set aside once", 1, keptAside().size());
        assertNull(row(AirBlockList.OPTS_KEY + "~kept-"));
    }

    @Test
    public void a_backup_reads_the_list_or_fails()
    {
        HelperGeneric.set_g_opts(AirBlockList.OPTS_KEY, list(A));
        db.failingGlobals.add(AirBlockList.OPTS_KEY);
        try
        {
            final List<AirBlockList.Entry> read = AirBlockList.snapshotOrFail();
            fail("a list that did not read came back with " + read.size() + " keys");
        }
        catch (HelperGeneric.GOptsUnread expected)
        {
            // the backup fails: it never says that no one is blocked
        }
    }

    @Test
    public void what_waits_for_the_list_is_never_done_in_a_profile_opened_during_its_read() throws Exception
    {
        final InMemoryOrma other = new InMemoryOrma();
        HelperGeneric.set_g_opts(AirBlockList.OPTS_KEY, list(A, B));
        db.failingGlobals.add(AirBlockList.OPTS_KEY);
        assertFalse("not taken off now", AirBlockList.unblock(A));
        final List<String> judged = Collections.synchronizedList(new ArrayList<>());
        assertTrue("it waits", AirBlockList.holdsUntilRead(() -> judged.add("of the profile before")));

        final CountDownLatch opened = new CountDownLatch(1);
        db.duringGlobalsRead.put(AirBlockList.OPTS_KEY, () -> {
            TrifaToxService.orma = other;
            opened.countDown();
        });
        db.failingGlobals.clear();
        assertTrue("another profile opened during a read of the list", opened.await(10L, TimeUnit.SECONDS));
        AirBlockList.awaitWritesForTest();
        AirBlockList.awaitWritesForTest();
        assertEquals(Collections.emptyList(), judged);
        assertNull("nothing of the profile before is written into this one", rowIn(other, AirBlockList.OPTS_KEY));
    }

    /** The value of {@code key} in {@code orma} as it keeps it. */
    private static String rowIn(final InMemoryOrma orma, final String key)
    {
        for (final TRIFADatabaseGlobalsNew row : orma.globals.all())
        {
            if (key.equals(row.key))
            {
                return row.value;
            }
        }
        return null;
    }
}
