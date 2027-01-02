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
 * KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): the invitations to groups that wait for Join or Decline (AirInviteStore) when
 * their read does not go through. They are not taken for none: nothing is kept for them and nothing is written over
 * them; an invitation that comes meanwhile waits unseen and is kept once they read, in the same profile only; the
 * invitations of a contact removed go once they read; Join and Decline of the person read them again at once and are
 * refused while they still do not read. A value this version cannot read stays as it is until a change is written,
 * which sets it aside under a key of its own first. What showed none hears once they read.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class InvitesUnreadTest
{
    private static final String INVITER = "A1".repeat(32);
    private static final String OTHER = "B2".repeat(32);
    private static final String GROUP_ONE = "11".repeat(32);
    private static final String GROUP_TWO = "22".repeat(32);
    private static final long T = 1_797_156_000_000L;

    private InMemoryOrma db;
    private long pauseWas;

    @Before
    public void setUp()
    {
        pauseWas = HelperGeneric.g_opts_unread_pause_ms;
        // No pause, so that no read here waits on the clock; one test sets a pause of its own.
        HelperGeneric.g_opts_unread_pause_ms = 0L;
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
    }

    @After
    public void tearDown() throws Exception
    {
        db.globalsReadsFail = false;
        db.failingGlobals.clear();
        AirInviteStore.awaitWritesForTest();
        TrifaToxService.orma = null;
        HelperGeneric.g_opts_unread_pause_ms = pauseWas;
    }

    private static AirInviteStore.Invite invite(final String id, final String inviter, final String group,
                                                final long at)
    {
        return AirInviteStore.Invite.of(id, AirInviteStore.Kind.GROUP, inviter, "Group " + id, group, 0, at);
    }

    private static String invites(final AirInviteStore.Invite... list)
    {
        return AirInviteStore.encode(Arrays.asList(list));
    }

    private static byte[] bytes(final String hex)
    {
        final byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++)
        {
            out[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }

    /** The rows of the globals table as the database keeps them, past the switch that fails reads. */
    private String row()
    {
        for (final TRIFADatabaseGlobalsNew row : db.globals.all())
        {
            if (AirInviteStore.OPTS_KEY.equals(row.key))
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
            if (row.key.startsWith(AirInviteStore.OPTS_KEY + "~kept-"))
            {
                assertTrue(row.key, row.key.matches(AirInviteStore.OPTS_KEY + "~kept-\\d+"));
                kept.add(row.value);
            }
        }
        return kept;
    }

    private static List<String> groups(final List<AirInviteStore.Invite> list)
    {
        final List<String> groups = new ArrayList<>();
        for (final AirInviteStore.Invite invite : list)
        {
            groups.add(invite.groupId().toLowerCase(java.util.Locale.ROOT));
        }
        return groups;
    }

    private static List<String> groupsOf(final String json)
    {
        return groups(AirInviteStore.decode(json));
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
    public void invitations_that_did_not_read_are_not_written_over_and_one_that_came_is_kept_once_they_read()
            throws Exception
    {
        final String stored = invites(invite("one", INVITER, GROUP_ONE, T));
        HelperGeneric.set_g_opts(AirInviteStore.OPTS_KEY, stored);
        db.failingGlobals.add(AirInviteStore.OPTS_KEY);
        assertTrue("no card while the invitations do not read", AirInviteStore.snapshot().isEmpty());
        assertNull("null while they do not read", AirInviteStore.readOrNull());
        assertNull(AirInviteStore.find("one"));
        AirInviteStore.add(AirInviteStore.Kind.GROUP, OTHER, "Group two", bytes(GROUP_TWO), 0, T + 1_000L);
        AirInviteStore.awaitWritesForTest();
        assertEquals("the invitations stay as they were", stored, row());

        db.failingGlobals.clear();
        awaitTrue("the invitation that came is kept once they read",
                  () -> Arrays.asList(GROUP_TWO, GROUP_ONE).equals(groupsOf(row())));
        assertEquals(Arrays.asList(GROUP_TWO, GROUP_ONE), groups(AirInviteStore.readOrNull()));
    }

    @Test
    public void decline_and_join_of_the_person_read_again_at_once_and_are_refused_while_they_do_not_read()
            throws Exception
    {
        HelperGeneric.g_opts_unread_pause_ms = 600_000L;
        final String stored = invites(invite("one", INVITER, GROUP_ONE, T));
        HelperGeneric.set_g_opts(AirInviteStore.OPTS_KEY, stored);
        db.failingGlobals.add(AirInviteStore.OPTS_KEY);
        assertEquals("Decline is refused", AirInviteStore.Taken.NOT_READ, AirInviteStore.removeByThePerson("one"));
        assertFalse("and so is Join", AirInviteStore.readsNow());
        AirInviteStore.awaitWritesForTest();
        assertEquals("the invitations stay as they were", stored, row());

        db.failingGlobals.clear();
        assertTrue("within the pause a card or a badge makes no read", AirInviteStore.snapshot().isEmpty());
        assertTrue("the person's Join reads at once", AirInviteStore.readsNow());
        assertEquals("and what it read is the invitations", Collections.singletonList(GROUP_ONE),
                     groups(AirInviteStore.snapshot()));
        assertEquals(AirInviteStore.Taken.TAKEN, AirInviteStore.removeByThePerson("one"));
        assertEquals(AirInviteStore.Taken.NOT_WAITING, AirInviteStore.removeByThePerson("one"));
        AirInviteStore.awaitWritesForTest();
        assertNull("the invitation went", row());
    }

    @Test
    public void an_invitation_that_came_waits_unseen_and_is_kept_once_they_read_in_the_same_profile_only()
            throws Exception
    {
        final List<String> judged = new CopyOnWriteArrayList<>();
        db.failingGlobals.add(AirInviteStore.OPTS_KEY);
        assertTrue("an invitation waits while the invitations do not read",
                   AirInviteStore.holdsUntilRead(() -> judged.add("invitation")));
        assertTrue("nothing judged yet", judged.isEmpty());
        db.failingGlobals.clear();
        awaitTrue("judged once they read", () -> judged.contains("invitation"));
        assertFalse("they read: what comes now is kept at once",
                    AirInviteStore.holdsUntilRead(() -> judged.add("now")));

        final InMemoryOrma before = new InMemoryOrma();
        TrifaToxService.orma = before;
        before.failingGlobals.add(AirInviteStore.OPTS_KEY);
        assertTrue(AirInviteStore.holdsUntilRead(() -> judged.add("of the profile before")));
        TrifaToxService.orma = db;
        assertFalse(AirInviteStore.holdsUntilRead(() -> judged.add("now")));
        AirInviteStore.awaitWritesForTest();
        AirInviteStore.awaitWritesForTest();
        assertEquals("what waited in another profile is never judged here", Collections.singletonList("invitation"),
                     judged);
    }

    @Test
    public void a_contact_removed_takes_their_invitations_once_they_read() throws Exception
    {
        final String stored = invites(invite("one", INVITER, GROUP_ONE, T), invite("two", OTHER, GROUP_TWO, T - 1L));
        HelperGeneric.set_g_opts(AirInviteStore.OPTS_KEY, stored);
        db.failingGlobals.add(AirInviteStore.OPTS_KEY);
        AirInviteStore.removeFrom(INVITER);
        AirInviteStore.forgetGroups(Collections.singleton(GROUP_TWO));
        AirInviteStore.awaitWritesForTest();
        assertEquals("the invitations stay as they were", stored, row());

        db.failingGlobals.clear();
        awaitTrue("their invitations go once they read", () -> Collections.singletonList(GROUP_TWO).equals(
                groupsOf(row())));
        // The groups we are in are asked again as the list is built: the card of one goes then.
        AirInviteStore.forgetGroups(Collections.singleton(GROUP_TWO));
        AirInviteStore.awaitWritesForTest();
        assertNull(row());
    }

    @Test
    public void a_value_this_version_cannot_read_stays_until_a_change_which_sets_it_aside_first() throws Exception
    {
        final String later = "{\"invitations of a later version\": []}";
        HelperGeneric.set_g_opts(AirInviteStore.OPTS_KEY, later);
        assertTrue(AirInviteStore.snapshot().isEmpty());
        AirInviteStore.awaitWritesForTest();
        assertEquals("not deleted at the read", later, row());

        AirInviteStore.add(AirInviteStore.Kind.GROUP, OTHER, "Group two", bytes(GROUP_TWO), 0, T);
        AirInviteStore.awaitWritesForTest();
        assertEquals("the invitations set aside", Collections.singletonList(later), keptAside());
        assertEquals(Collections.singletonList(GROUP_TWO), groupsOf(row()));
        AirInviteStore.add(AirInviteStore.Kind.GROUP, INVITER, "Group one", bytes(GROUP_ONE), 0, T);
        AirInviteStore.awaitWritesForTest();
        assertEquals("set aside once", 1, keptAside().size());
    }

    @Test
    public void what_showed_no_invitations_hears_once_they_read() throws Exception
    {
        HelperGeneric.set_g_opts(AirInviteStore.OPTS_KEY, invites(invite("one", INVITER, GROUP_ONE, T)));
        final AtomicInteger heard = new AtomicInteger();
        final AirInviteStore.Listener listener = heard::incrementAndGet;
        AirInviteStore.addListener(listener);
        try
        {
            db.failingGlobals.add(AirInviteStore.OPTS_KEY);
            assertTrue("no card while the invitations do not read", AirInviteStore.snapshot().isEmpty());
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals("nothing heard while they do not read", 0, heard.get());

            db.failingGlobals.clear();
            awaitTrue("heard once they read by themselves", () -> {
                shadowOf(Looper.getMainLooper()).idle();
                return heard.get() > 0;
            });
            assertEquals(Collections.singletonList(GROUP_ONE), groups(AirInviteStore.snapshot()));
        }
        finally
        {
            AirInviteStore.removeListener(listener);
        }
    }

    @Test
    public void what_waits_for_the_invitations_is_never_done_in_a_profile_opened_during_their_read() throws Exception
    {
        final InMemoryOrma other = new InMemoryOrma();
        final List<String> judged = new CopyOnWriteArrayList<>();
        db.failingGlobals.add(AirInviteStore.OPTS_KEY);
        assertTrue("it waits", AirInviteStore.holdsUntilRead(() -> judged.add("of the profile before")));
        AirInviteStore.add(AirInviteStore.Kind.GROUP, OTHER, "Group two", bytes(GROUP_TWO), 0, T);

        final CountDownLatch opened = new CountDownLatch(1);
        db.duringGlobalsRead.put(AirInviteStore.OPTS_KEY, () -> {
            TrifaToxService.orma = other;
            opened.countDown();
        });
        db.failingGlobals.clear();
        assertTrue("another profile opened during a read of the invitations", opened.await(10L, TimeUnit.SECONDS));
        AirInviteStore.awaitWritesForTest();
        AirInviteStore.awaitWritesForTest();
        assertEquals(Collections.emptyList(), judged);
        assertTrue("nothing of the profile before went into this one", AirInviteStore.snapshot().isEmpty());
    }
}
