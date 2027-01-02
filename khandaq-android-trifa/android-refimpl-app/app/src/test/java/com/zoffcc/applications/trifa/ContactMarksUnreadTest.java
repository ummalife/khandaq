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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): the marks of verified keys (AirContactMarks) when their read does not go
 * through. They are not taken for none: Verify of the person reads them again at once and is refused while they still
 * do not read, nothing is written over them, a contact removed meanwhile is forgotten once they read, and a backup
 * fails rather than say that no key was verified. A value this version cannot read is not deleted at the read; the
 * person's change sets it aside under a key of its own first. The hours of an older version still go at the read.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class ContactMarksUnreadTest
{
    private static final String A = "A1".repeat(32);
    private static final String B = "B2".repeat(32);

    private InMemoryOrma db;
    private long pauseWas;
    private long delayWas;

    @Before
    public void setUp()
    {
        pauseWas = HelperGeneric.g_opts_unread_pause_ms;
        delayWas = AirContactMarks.writeDelayMs;
        // No pause, so that no read here waits on the clock; the pause has a test of its own.
        HelperGeneric.g_opts_unread_pause_ms = 0L;
        AirContactMarks.writeDelayMs = 0L;
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
    }

    @After
    public void tearDown() throws Exception
    {
        db.globalsReadsFail = false;
        db.failingGlobals.clear();
        AirContactMarks.awaitWritesForTest();
        TrifaToxService.orma = null;
        HelperGeneric.g_opts_unread_pause_ms = pauseWas;
        AirContactMarks.writeDelayMs = delayWas;
    }

    private static String marks(final Object... keyThenMs)
    {
        final Map<String, AirContactMarks.Contact> contacts = new HashMap<>();
        for (int i = 0; i < keyThenMs.length; i += 2)
        {
            contacts.put(AirContactMarks.hashedKey((String) keyThenMs[i]),
                         new AirContactMarks.Contact((Long) keyThenMs[i + 1]));
        }
        return AirContactMarks.encode(contacts);
    }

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
            if (row.key.startsWith(AirContactMarks.OPTS_KEY + "~kept-"))
            {
                assertTrue(row.key, row.key.matches("air_contact_marks~kept-\\d+"));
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
    public void verify_is_refused_while_the_marks_do_not_read_and_nothing_is_written_over_them() throws Exception
    {
        HelperGeneric.set_g_opts(AirContactMarks.OPTS_KEY, marks(A, 111L));
        db.failingGlobals.add(AirContactMarks.OPTS_KEY);
        assertEquals("not verified while the marks do not read", 0L, AirContactMarks.verifiedMs(A));
        assertFalse("Verify is refused", AirContactMarks.setVerified(B, 222L));
        AirContactMarks.awaitWritesForTest();
        assertEquals("the marks stay as they were", marks(A, 111L), row(AirContactMarks.OPTS_KEY));

        db.failingGlobals.clear();
        assertEquals("they read again", 111L, AirContactMarks.verifiedMs(A));
        assertTrue(AirContactMarks.setVerified(B, 222L));
        AirContactMarks.awaitWritesForTest();
        assertEquals(marks(A, 111L, B, 222L), row(AirContactMarks.OPTS_KEY));
    }

    @Test
    public void a_value_this_version_cannot_read_is_not_deleted_and_the_person_s_change_sets_it_aside() throws Exception
    {
        final String unreadable = "{\"marks of a later version\": {";
        HelperGeneric.set_g_opts(AirContactMarks.OPTS_KEY, unreadable);
        assertEquals(0L, AirContactMarks.verifiedMs(A));
        AirContactMarks.awaitWritesForTest();
        assertEquals("not deleted at the read", unreadable, row(AirContactMarks.OPTS_KEY));
        assertTrue(keptAside().isEmpty());

        assertTrue(AirContactMarks.setVerified(A, 333L));
        AirContactMarks.awaitWritesForTest();
        assertEquals(marks(A, 333L), row(AirContactMarks.OPTS_KEY));
        assertEquals(Collections.singletonList(unreadable), keptAside());
        assertTrue(AirContactMarks.setVerified(B, 444L));
        AirContactMarks.awaitWritesForTest();
        assertEquals("set aside once", 1, keptAside().size());
    }

    @Test
    public void the_hours_of_an_older_version_still_go_at_the_first_read() throws Exception
    {
        final String hash = AirContactMarks.hashedKey(A);
        HelperGeneric.set_g_opts(AirContactMarks.OPTS_KEY, "{\"" + hash + "\":{\"verified_ms\":5,\"hours\":[1,2]}}");
        assertEquals(5L, AirContactMarks.verifiedMs(A));
        AirContactMarks.awaitWritesForTest();
        assertEquals(marks(A, 5L), row(AirContactMarks.OPTS_KEY));
        assertTrue("a value read is no value set aside", keptAside().isEmpty());
    }

    @Test
    public void a_contact_removed_while_the_marks_do_not_read_is_forgotten_once_they_read() throws Exception
    {
        HelperGeneric.set_g_opts(AirContactMarks.OPTS_KEY, marks(A, 111L, B, 222L));
        db.failingGlobals.add(AirContactMarks.OPTS_KEY);
        AirContactMarks.forget(A);
        AirContactMarks.awaitWritesForTest();
        assertEquals(marks(A, 111L, B, 222L), row(AirContactMarks.OPTS_KEY));

        db.failingGlobals.clear();
        awaitTrue("forgotten once the marks read", () -> marks(B, 222L).equals(row(AirContactMarks.OPTS_KEY)));
        assertEquals(0L, AirContactMarks.verifiedMs(A));
        assertEquals(222L, AirContactMarks.verifiedMs(B));
    }

    @Test
    public void a_backup_reads_the_marks_or_fails()
    {
        HelperGeneric.set_g_opts(AirContactMarks.OPTS_KEY, marks(A, 111L));
        db.failingGlobals.add(AirContactMarks.OPTS_KEY);
        try
        {
            final long read = AirContactMarks.verifiedMsOrFail(A);
            fail("marks that did not read came back with " + read);
        }
        catch (HelperGeneric.GOptsUnread expected)
        {
            // the backup fails: it never says that the key was not verified
        }
    }

    @Test
    public void a_removal_waits_for_the_marks_of_its_profile_though_another_opened_during_their_read() throws Exception
    {
        final InMemoryOrma other = new InMemoryOrma();
        HelperGeneric.set_g_opts(AirContactMarks.OPTS_KEY, marks(A, 111L, B, 222L));
        db.failingGlobals.add(AirContactMarks.OPTS_KEY);
        AirContactMarks.forget(A);

        final CountDownLatch opened = new CountDownLatch(1);
        db.duringGlobalsRead.put(AirContactMarks.OPTS_KEY, () -> {
            TrifaToxService.orma = other;
            opened.countDown();
        });
        db.failingGlobals.clear();
        assertTrue("another profile opened during a read of the marks", opened.await(10L, TimeUnit.SECONDS));
        AirContactMarks.awaitWritesForTest();
        AirContactMarks.awaitWritesForTest();
        assertNull("nothing of the profile before is written into this one", rowIn(other, AirContactMarks.OPTS_KEY));

        TrifaToxService.orma = db;
        assertEquals(222L, AirContactMarks.verifiedMs(B));
        AirContactMarks.awaitWritesForTest();
        assertEquals("forgotten once the marks read in their profile", marks(B, 222L), row(AirContactMarks.OPTS_KEY));
        assertEquals(0L, AirContactMarks.verifiedMs(A));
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
