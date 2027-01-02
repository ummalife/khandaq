package com.zoffcc.applications.trifa;

import android.app.Application;
import android.os.Looper;

import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.TRIFADatabaseGlobalsNew;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): the requests that wait for an answer, the marks of the requests we accepted,
 * the offers answered and the contacts a restore brought (AirRequestStore), when a read of one of them does not go
 * through. None is taken for a value that is not there: nothing is kept for it and nothing is written over it; what an
 * automatic change or a request that came asks of it waits, and is done once it reads, in the same profile only; Accept
 * and Decline of the person read it again at once and are refused while it still does not read. A read not asked for by
 * the person waits out a pause after a read that failed. A value this version cannot read stays as it is until a change
 * is written, which sets it aside under a key of its own first. What showed none hears once it reads.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class RequestsUnreadTest
{
    private static final String A = "A1".repeat(32);
    private static final String B = "B2".repeat(32);
    private static final String C = "C3".repeat(32);
    private static final String GROUP = "7a".repeat(32);
    private static final String MEMBER = "D4".repeat(32);
    private static final String NONCE = "0123456789abcdef";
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
        AirRequestStore.awaitWritesForTest();
        TrifaToxService.orma = null;
        HelperGeneric.g_opts_unread_pause_ms = pauseWas;
    }

    private static String requests(final String... keys)
    {
        final List<AirRequestStore.Pending> list = new ArrayList<>();
        long at = T;
        for (final String key : keys)
        {
            list.add(AirRequestStore.Pending.of(key, "hello", at));
            at -= 1_000L;
        }
        return AirRequestStore.encode(list);
    }

    private static AirRequestStore.GroupOffer offer()
    {
        return new AirRequestStore.GroupOffer(B + "00000000" + "1234", GROUP, MEMBER, NONCE, "", "");
    }

    private static String offers()
    {
        return AirRequestStore.encode(Collections.singletonList(AirRequestStore.Pending.fromGroup(B, offer(), T)));
    }

    private static String answered(final String... keys)
    {
        return AirRequestStore.encodeAnswered(Arrays.asList(keys));
    }

    private static String offerKey()
    {
        return AirRequestStore.offerKey(GROUP, MEMBER, NONCE);
    }

    private static String otherOfferKey()
    {
        return AirRequestStore.offerKey(GROUP, C, "fedcba9876543210");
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

    private List<String> keptAside(final String key)
    {
        final List<String> kept = new ArrayList<>();
        for (final TRIFADatabaseGlobalsNew row : db.globals.all())
        {
            if (row.key.startsWith(key + "~kept-"))
            {
                assertTrue(row.key, row.key.matches(key + "~kept-\\d+"));
                kept.add(row.value);
            }
        }
        return kept;
    }

    private static List<String> keys(final List<AirRequestStore.Pending> list)
    {
        final List<String> keys = new ArrayList<>();
        for (final AirRequestStore.Pending pending : list)
        {
            keys.add(pending.publicKey);
        }
        return keys;
    }

    private static List<String> keysOf(final String json)
    {
        return keys(AirRequestStore.decode(json, 1000));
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
    public void requests_that_did_not_read_are_not_written_over_and_one_that_came_is_kept_once_they_read()
            throws Exception
    {
        HelperGeneric.set_g_opts(AirRequestStore.OPTS_KEY, requests(A));
        db.failingGlobals.add(AirRequestStore.OPTS_KEY);
        assertTrue("no card while the requests do not read", AirRequestStore.snapshot().isEmpty());
        assertNull("null while they do not read", AirRequestStore.readOrNull());
        AirRequestStore.add(B, "hello", T + 1_000L);
        AirRequestStore.awaitWritesForTest();
        assertEquals("the requests stay as they were", requests(A), row(AirRequestStore.OPTS_KEY));

        db.failingGlobals.clear();
        awaitTrue("the request that came is kept once they read",
                  () -> Arrays.asList(B, A).equals(keysOf(row(AirRequestStore.OPTS_KEY))));
        assertEquals(Arrays.asList(B, A), keys(AirRequestStore.readOrNull()));
    }

    @Test
    public void the_person_s_accept_reads_again_at_once_and_is_refused_while_the_marks_do_not_read() throws Exception
    {
        HelperGeneric.set_g_opts(AirRequestStore.OPTS_KEY, requests(A));
        HelperGeneric.set_g_opts(AirRequestStore.ACCEPTED_OPTS_KEY, requests(C));
        db.failingGlobals.add(AirRequestStore.ACCEPTED_OPTS_KEY);
        assertFalse("Accept is refused: nothing is marked", AirRequestStore.markAcceptedByThePerson(A));
        AirRequestStore.awaitWritesForTest();
        assertEquals("the marks stay as they were", requests(C), row(AirRequestStore.ACCEPTED_OPTS_KEY));
        assertEquals("the request still waits", Collections.singletonList(A), keys(AirRequestStore.snapshot()));

        db.failingGlobals.clear();
        assertTrue(AirRequestStore.markAcceptedByThePerson(A));
        AirRequestStore.awaitWritesForTest();
        assertEquals(Arrays.asList(A, C), keysOf(row(AirRequestStore.ACCEPTED_OPTS_KEY)));
        assertEquals(T, AirRequestStore.acceptedRequestMs(A));
    }

    @Test
    public void a_decline_reads_again_at_once_and_is_refused_while_the_offers_answered_do_not_read() throws Exception
    {
        HelperGeneric.set_g_opts(AirRequestStore.OPTS_KEY, offers());
        HelperGeneric.set_g_opts(AirRequestStore.ANSWERED_OPTS_KEY, answered(otherOfferKey()));
        db.failingGlobals.add(AirRequestStore.OPTS_KEY);
        db.failingGlobals.add(AirRequestStore.ANSWERED_OPTS_KEY);
        assertEquals("requests that do not read decline nothing", AirRequestStore.Declined.NOT_READ,
                     AirRequestStore.declineByThePerson(B));
        db.failingGlobals.remove(AirRequestStore.OPTS_KEY);
        assertEquals("nor do the offers answered that do not read", AirRequestStore.Declined.NOT_READ,
                     AirRequestStore.declineByThePerson(B));
        AirRequestStore.awaitWritesForTest();
        assertEquals("the offer still waits", offers(), row(AirRequestStore.OPTS_KEY));
        assertEquals("the answers stay as they were", answered(otherOfferKey()),
                     row(AirRequestStore.ANSWERED_OPTS_KEY));

        db.failingGlobals.clear();
        assertEquals(AirRequestStore.Declined.DECLINED, AirRequestStore.declineByThePerson(B));
        AirRequestStore.awaitWritesForTest();
        assertNull("the offer went", row(AirRequestStore.OPTS_KEY));
        assertEquals(answered(otherOfferKey(), offerKey()), row(AirRequestStore.ANSWERED_OPTS_KEY));
        assertEquals(AirRequestStore.Declined.NOT_WAITING, AirRequestStore.declineByThePerson(B));
    }

    @Test
    public void a_request_or_an_offer_waits_unseen_while_the_requests_or_the_answers_do_not_read() throws Exception
    {
        HelperGeneric.set_g_opts(AirRequestStore.OPTS_KEY, requests(A));
        final List<String> judged = new CopyOnWriteArrayList<>();
        db.failingGlobals.add(AirRequestStore.OPTS_KEY);
        assertTrue("a request waits while the requests do not read",
                   AirRequestStore.holdsUntilRead(() -> judged.add("request")));
        assertTrue("nothing judged yet", judged.isEmpty());
        db.failingGlobals.clear();
        awaitTrue("judged once they read", () -> judged.contains("request"));

        db.failingGlobals.add(AirRequestStore.ANSWERED_OPTS_KEY);
        assertTrue("an offer waits while the offers answered do not read",
                   AirRequestStore.holdsUntilRead(() -> judged.add("offer")));
        db.failingGlobals.clear();
        awaitTrue("judged once they read", () -> judged.contains("offer"));

        assertFalse("both read: what comes now is judged at once",
                    AirRequestStore.holdsUntilRead(() -> judged.add("now")));
        AirRequestStore.awaitWritesForTest();
        assertEquals(Arrays.asList("request", "offer"), judged);
    }

    @Test
    public void what_waits_for_the_requests_of_one_profile_is_never_judged_in_another() throws Exception
    {
        final List<String> judged = new CopyOnWriteArrayList<>();
        db.failingGlobals.add(AirRequestStore.OPTS_KEY);
        assertTrue("it waits", AirRequestStore.holdsUntilRead(() -> judged.add("of the profile before")));
        AirRequestStore.add(A, "of the profile before", T);

        final InMemoryOrma other = new InMemoryOrma();
        TrifaToxService.orma = other;
        assertFalse("the requests of the other profile read", AirRequestStore.holdsUntilRead(() -> judged.add("now")));
        AirRequestStore.awaitWritesForTest();
        AirRequestStore.awaitWritesForTest();
        assertEquals(Collections.emptyList(), judged);
        assertTrue("nothing of the profile before went into this one", AirRequestStore.snapshot().isEmpty());
        TrifaToxService.orma = db;
    }

    @Test
    public void automatic_changes_wait_for_their_value_and_are_made_once_it_reads() throws Exception
    {
        HelperGeneric.set_g_opts(AirRequestStore.OPTS_KEY, AirRequestStore.encode(Arrays.asList(
                AirRequestStore.Pending.of(A, "hello", T), AirRequestStore.Pending.fromGroup(B, offer(), T - 1_000L))));
        final String waiting = row(AirRequestStore.OPTS_KEY);
        HelperGeneric.set_g_opts(AirRequestStore.ACCEPTED_OPTS_KEY, requests(C));
        HelperGeneric.set_g_opts(AirRequestStore.ANSWERED_OPTS_KEY, answered(otherOfferKey()));
        HelperGeneric.set_g_opts(AirRequestStore.RESTORED_OPTS_KEY, requests(C));
        db.globalsReadsFail = true;

        // Block takes the request of the key it blocks; a member's name comes after the offer; the contact accepted
        // and brought by a restore is removed; an accept of an offer ends, which keeps it answered.
        AirRequestStore.remove(A);
        AirRequestStore.nameMember(B, "Reader");
        AirRequestStore.forgetAccepted(C);
        AirRequestStore.markAnswered(offer());
        AirRequestStore.forget(Collections.singletonList(B));
        AirRequestStore.awaitWritesForTest();
        assertEquals("the answers stay as they were", answered(otherOfferKey()),
                     row(AirRequestStore.ANSWERED_OPTS_KEY));
        assertEquals("the requests stay as they were", waiting, row(AirRequestStore.OPTS_KEY));
        assertEquals("the marks stay as they were", requests(C), row(AirRequestStore.ACCEPTED_OPTS_KEY));
        assertEquals("the restored stay as they were", requests(C), row(AirRequestStore.RESTORED_OPTS_KEY));

        db.globalsReadsFail = false;
        awaitTrue("the request of the key blocked goes once the requests read, the offer takes the name",
                  () -> {
                      final List<AirRequestStore.Pending> now = AirRequestStore.decode(row(AirRequestStore.OPTS_KEY));
                      return now.size() == 1 && B.equals(now.get(0).publicKey)
                             && "Reader".equals(now.get(0).group.memberName);
                  });
        awaitTrue("the mark of a contact removed goes once the marks read",
                  () -> row(AirRequestStore.ACCEPTED_OPTS_KEY) == null);
        awaitTrue("so does the mark of the restore", () -> row(AirRequestStore.RESTORED_OPTS_KEY) == null);
        awaitTrue("the offer is answered once the answers read",
                  () -> answered(otherOfferKey(), offerKey()).equals(row(AirRequestStore.ANSWERED_OPTS_KEY)));
        assertEquals(AirRequestStore.NOT_ACCEPTED, AirRequestStore.acceptedRequestMs(C));
        assertEquals(AirRequestStore.NOT_RESTORED, AirRequestStore.restoredSeenMs(C));
        assertTrue(AirRequestStore.isAnswered(GROUP, MEMBER, NONCE));
    }

    @Test
    public void a_value_this_version_cannot_read_stays_until_a_change_which_sets_it_aside_first() throws Exception
    {
        final String later = "{\"requests of a later version\": []}";
        final String laterMarks = "{\"marks of a later version\": []}";
        final String laterAnswers = "{\"answers of a later version\": []}";
        final String laterRestored = "{\"restored of a later version\": []}";
        HelperGeneric.set_g_opts(AirRequestStore.OPTS_KEY, later);
        HelperGeneric.set_g_opts(AirRequestStore.ACCEPTED_OPTS_KEY, laterMarks);
        HelperGeneric.set_g_opts(AirRequestStore.ANSWERED_OPTS_KEY, laterAnswers);
        HelperGeneric.set_g_opts(AirRequestStore.RESTORED_OPTS_KEY, laterRestored);
        assertTrue(AirRequestStore.snapshot().isEmpty());
        assertEquals(AirRequestStore.NOT_ACCEPTED, AirRequestStore.acceptedRequestMs(A));
        assertFalse(AirRequestStore.isAnswered(GROUP, MEMBER, NONCE));
        assertEquals(AirRequestStore.NOT_RESTORED, AirRequestStore.restoredSeenMs(A));
        AirRequestStore.awaitWritesForTest();
        assertEquals("not deleted at the read", later, row(AirRequestStore.OPTS_KEY));
        assertEquals(laterMarks, row(AirRequestStore.ACCEPTED_OPTS_KEY));
        assertEquals(laterAnswers, row(AirRequestStore.ANSWERED_OPTS_KEY));
        assertEquals(laterRestored, row(AirRequestStore.RESTORED_OPTS_KEY));

        AirRequestStore.add(AirRequestStore.Pending.fromGroup(B, offer(), T));
        AirRequestStore.add(A, "hello", T - 1_000L);
        assertTrue(AirRequestStore.markAcceptedByThePerson(A));
        assertEquals(AirRequestStore.Declined.DECLINED, AirRequestStore.declineByThePerson(B));
        AirRequestStore.markRestored(Collections.singletonMap(C, T));
        AirRequestStore.awaitWritesForTest();
        assertEquals("the requests set aside", Collections.singletonList(later), keptAside(AirRequestStore.OPTS_KEY));
        assertEquals("the marks set aside", Collections.singletonList(laterMarks),
                     keptAside(AirRequestStore.ACCEPTED_OPTS_KEY));
        assertEquals("the answers set aside", Collections.singletonList(laterAnswers),
                     keptAside(AirRequestStore.ANSWERED_OPTS_KEY));
        assertEquals("the restored set aside", Collections.singletonList(laterRestored),
                     keptAside(AirRequestStore.RESTORED_OPTS_KEY));
        assertEquals(Collections.singletonList(A), keysOf(row(AirRequestStore.OPTS_KEY)));
        assertEquals(Collections.singletonList(A), keysOf(row(AirRequestStore.ACCEPTED_OPTS_KEY)));
        assertEquals(answered(offerKey()), row(AirRequestStore.ANSWERED_OPTS_KEY));
        assertEquals(Collections.singletonList(C), keysOf(row(AirRequestStore.RESTORED_OPTS_KEY)));

        AirRequestStore.add(C, "hello", T);
        AirRequestStore.awaitWritesForTest();
        assertEquals("set aside once", 1, keptAside(AirRequestStore.OPTS_KEY).size());
    }

    @Test
    public void the_marks_of_a_restore_set_aside_a_value_this_version_cannot_read_though_nothing_read_it_before()
    {
        final String laterRestored = "{\"restored of a later version\": []}";
        HelperGeneric.set_g_opts(AirRequestStore.RESTORED_OPTS_KEY, laterRestored);
        AirRequestStore.markRestored(Collections.singletonMap(C, T));
        assertEquals("the restored set aside", Collections.singletonList(laterRestored),
                     keptAside(AirRequestStore.RESTORED_OPTS_KEY));
        assertEquals(Collections.singletonList(C), keysOf(row(AirRequestStore.RESTORED_OPTS_KEY)));
    }

    @Test
    public void the_mark_of_an_accept_the_app_makes_waits_for_the_requests_and_takes_the_time_of_the_request()
            throws Exception
    {
        // The member who accepted our offer becomes a contact, marked as Accept on a card marks: by the app.
        HelperGeneric.set_g_opts(AirRequestStore.OPTS_KEY, requests(A));
        db.failingGlobals.add(AirRequestStore.OPTS_KEY);
        AirRequestStore.markAccepted(A);
        AirRequestStore.awaitWritesForTest();
        assertNull("nothing is marked while the requests do not read", row(AirRequestStore.ACCEPTED_OPTS_KEY));

        db.failingGlobals.clear();
        awaitTrue("marked with the time of the request once they read",
                  () -> Collections.singletonList(A).equals(keysOf(row(AirRequestStore.ACCEPTED_OPTS_KEY))));
        assertEquals(T, AirRequestStore.acceptedRequestMs(A));
    }

    @Test
    public void the_mark_of_an_accept_the_app_makes_waits_for_the_marks_and_is_made_once_they_read() throws Exception
    {
        HelperGeneric.set_g_opts(AirRequestStore.OPTS_KEY, requests(A));
        HelperGeneric.set_g_opts(AirRequestStore.ACCEPTED_OPTS_KEY, requests(C));
        db.failingGlobals.add(AirRequestStore.ACCEPTED_OPTS_KEY);
        AirRequestStore.markAccepted(A);
        AirRequestStore.awaitWritesForTest();
        assertEquals("the marks stay as they were", requests(C), row(AirRequestStore.ACCEPTED_OPTS_KEY));

        db.failingGlobals.clear();
        awaitTrue("marked once the marks read",
                  () -> Arrays.asList(A, C).equals(keysOf(row(AirRequestStore.ACCEPTED_OPTS_KEY))));
        assertEquals(T, AirRequestStore.acceptedRequestMs(A));
    }

    @Test
    public void what_showed_no_requests_hears_once_they_read() throws Exception
    {
        HelperGeneric.set_g_opts(AirRequestStore.OPTS_KEY, requests(A));
        final AtomicInteger heard = new AtomicInteger();
        final AirRequestStore.Listener listener = heard::incrementAndGet;
        AirRequestStore.addListener(listener);
        try
        {
            db.failingGlobals.add(AirRequestStore.OPTS_KEY);
            assertTrue("no card while the requests do not read", AirRequestStore.snapshot().isEmpty());
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals("nothing heard while they do not read", 0, heard.get());

            db.failingGlobals.clear();
            awaitTrue("heard once they read by themselves", () -> {
                shadowOf(Looper.getMainLooper()).idle();
                return heard.get() > 0;
            });
            assertEquals(Collections.singletonList(A), keys(AirRequestStore.snapshot()));
        }
        finally
        {
            AirRequestStore.removeListener(listener);
        }
    }

    @Test
    public void a_read_not_asked_for_by_the_person_waits_out_the_pause_and_the_person_s_accept_reads_at_once()
            throws Exception
    {
        HelperGeneric.g_opts_unread_pause_ms = 600_000L;
        HelperGeneric.set_g_opts(AirRequestStore.OPTS_KEY, requests(A));
        db.failingGlobals.add(AirRequestStore.OPTS_KEY);
        assertTrue(AirRequestStore.snapshot().isEmpty());
        db.failingGlobals.clear();
        assertTrue("within the pause a card or a badge makes no read", AirRequestStore.snapshot().isEmpty());
        assertTrue("the person's Accept reads at once", AirRequestStore.markAcceptedByThePerson(A));
        assertEquals("and what it read is the requests", Collections.singletonList(A),
                     keys(AirRequestStore.snapshot()));
        AirRequestStore.awaitWritesForTest();
        assertEquals(Collections.singletonList(A), keysOf(row(AirRequestStore.ACCEPTED_OPTS_KEY)));
    }

    @Test
    public void what_waits_for_the_requests_is_never_done_in_a_profile_opened_during_their_read() throws Exception
    {
        final InMemoryOrma other = new InMemoryOrma();
        final List<String> judged = new CopyOnWriteArrayList<>();
        db.failingGlobals.add(AirRequestStore.OPTS_KEY);
        assertTrue("it waits", AirRequestStore.holdsUntilRead(() -> judged.add("of the profile before")));
        AirRequestStore.add(A, "of the profile before", T);

        final CountDownLatch opened = new CountDownLatch(1);
        db.duringGlobalsRead.put(AirRequestStore.OPTS_KEY, () -> {
            TrifaToxService.orma = other;
            opened.countDown();
        });
        db.failingGlobals.clear();
        assertTrue("another profile opened during a read of the requests", opened.await(10L, TimeUnit.SECONDS));
        AirRequestStore.awaitWritesForTest();
        AirRequestStore.awaitWritesForTest();
        assertEquals(Collections.emptyList(), judged);
        assertTrue("nothing of the profile before went into this one", AirRequestStore.snapshot().isEmpty());
    }
}
