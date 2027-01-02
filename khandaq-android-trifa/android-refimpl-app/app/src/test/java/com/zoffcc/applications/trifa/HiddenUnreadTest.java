package com.zoffcc.applications.trifa;

import android.app.Application;
import android.os.Looper;

import com.zoffcc.applications.sorm.GroupMessage;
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
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): the members of groups this profile hides (GroupHiddenMembers), when a read of
 * their list does not go through. It is never taken for a list of nobody: nothing is kept for it and nothing is
 * written over it; Hide and Show of the person read it again at once and are refused while it still does not read;
 * what asks it (an offer, the notification of a text) waits, and is done once it reads, in the same profile only. A
 * read not asked for by the person waits out a pause after a read that failed. Once it reads, the texts of a member
 * hidden that came meanwhile are kept read, as a hide keeps them, and what shows the list hears. A list this version
 * cannot read stays as it is until Hide or Show writes, which sets it aside under a key of its own first. A backup
 * fails while it does not read. Nobody counts as hidden while it does not read, whatever the list of the profile open
 * before held.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class HiddenUnreadTest
{
    private static final String GROUP = "7a".repeat(32);
    private static final String K1 = "A1".repeat(32);
    private static final String K2 = "B2".repeat(32);
    private static final String K3 = "C3".repeat(32);
    private static final String K4 = "D4".repeat(32);
    private static final String K5 = "E5".repeat(32);
    private static final String KEY = GroupHiddenMembers.OPTS_KEY;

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
        GroupHiddenMembers.useStoreForTest(null);
    }

    @After
    public void tearDown() throws Exception
    {
        db.globalsReadsFail = false;
        db.failingGlobals.clear();
        GroupHiddenMembers.awaitWritesForTest();
        TrifaToxService.orma = null;
        GroupHiddenMembers.useStoreForTest(null);
        HelperGeneric.g_opts_unread_pause_ms = pauseWas;
    }

    private static String line(final String memberKey)
    {
        return GROUP + ":" + memberKey;
    }

    /** The value of a row of the globals table as the database keeps it, past the switch that fails reads. */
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

    /** A text of a member in the group, unread, as it is stored. */
    private long text(final String memberKey, final String words)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = GROUP;
        m.tox_group_peer_pubkey = memberKey;
        m.direction = 0;
        m.is_new = true;
        m.text = words;
        return db.insertIntoGroupMessage(m);
    }

    private boolean unread(final long id)
    {
        return db.selectFromGroupMessage().idEq(id).toList().get(0).is_new;
    }

    private static void await(final String what, final BooleanSupplier done) throws InterruptedException
    {
        final long until = System.nanoTime() + 10_000_000_000L;
        while (!done.getAsBoolean())
        {
            if (System.nanoTime() > until)
            {
                fail(what);
            }
            Thread.sleep(5L);
        }
    }

    @Test
    public void a_list_that_does_not_read_is_never_kept_for_a_list_of_nobody()
    {
        HelperGeneric.set_g_opts(KEY, line(K1) + "\n" + line(K2));
        db.globalsReadsFail = true;
        assertFalse(GroupHiddenMembers.isHidden(GROUP, K1));
        assertTrue(GroupHiddenMembers.snapshot().isEmpty());
        db.globalsReadsFail = false;
        assertTrue("read again, not kept as a list of nobody", GroupHiddenMembers.isHidden(GROUP, K1));
        assertTrue(GroupHiddenMembers.isHidden(GROUP, K2));
    }

    @Test
    public void nobody_counts_as_hidden_while_the_list_does_not_read_whatever_the_profile_before_hid()
    {
        // The list of the profile open before, read: a member is hidden there.
        final InMemoryOrma before = new InMemoryOrma();
        TrifaToxService.orma = before;
        HelperGeneric.set_g_opts(KEY, line(K1));
        assertTrue(GroupHiddenMembers.isHidden(GROUP, K1));
        assertTrue(GroupHiddenMembers.isHiddenKey(K1));
        // This profile opens, and its list does not read.
        TrifaToxService.orma = db;
        db.globalsReadsFail = true;
        assertFalse("hidden in the profile before", GroupHiddenMembers.isHidden(GROUP, K1));
        assertFalse("its key hidden in the profile before", GroupHiddenMembers.isHiddenKey(K1));
        assertTrue("the list of the profile before", GroupHiddenMembers.snapshot().isEmpty());
    }

    @Test
    public void hide_and_show_of_the_person_read_again_and_are_refused_while_the_list_does_not_read() throws Exception
    {
        final String stored = line(K1) + "\n" + line(K2);
        HelperGeneric.set_g_opts(KEY, stored);
        db.globalsReadsFail = true;
        assertEquals(GroupHiddenMembers.Changed.NOT_READ, GroupHiddenMembers.setHiddenByThePerson(GROUP, K3, true));
        assertEquals(GroupHiddenMembers.Changed.NOT_READ, GroupHiddenMembers.setHiddenByThePerson(GROUP, K1, false));
        GroupHiddenMembers.awaitWritesForTest();
        assertEquals("nothing written over the list", stored, row(KEY));
        db.globalsReadsFail = false;
        assertEquals(GroupHiddenMembers.Changed.CHANGED, GroupHiddenMembers.setHiddenByThePerson(GROUP, K3, true));
        GroupHiddenMembers.awaitWritesForTest();
        assertEquals(stored + "\n" + line(K3), row(KEY));
    }

    @Test
    public void a_read_not_asked_for_by_the_person_waits_out_the_pause_and_hide_reads_at_once() throws Exception
    {
        HelperGeneric.g_opts_unread_pause_ms = 600_000L;
        HelperGeneric.set_g_opts(KEY, line(K1));
        db.globalsReadsFail = true;
        assertFalse(GroupHiddenMembers.isHidden(GROUP, K1));
        db.globalsReadsFail = false;
        assertFalse("within the pause, not read again", GroupHiddenMembers.isHidden(GROUP, K1));
        assertEquals(GroupHiddenMembers.Changed.CHANGED, GroupHiddenMembers.setHiddenByThePerson(GROUP, K2, true));
        assertTrue("Hide of the person read it", GroupHiddenMembers.isHidden(GROUP, K1));
        GroupHiddenMembers.awaitWritesForTest();
        assertEquals(line(K1) + "\n" + line(K2), row(KEY));
    }

    @Test
    public void what_waits_for_the_list_runs_once_it_reads_and_never_in_another_profile() throws Exception
    {
        HelperGeneric.set_g_opts(KEY, line(K1));
        db.globalsReadsFail = true;
        final List<String> ran = new CopyOnWriteArrayList<>();
        assertTrue(GroupHiddenMembers.holdsUntilRead(() -> ran.add("of the first profile")));
        // Another profile opens and reads: what waited for the first one never runs.
        TrifaToxService.orma = new InMemoryOrma();
        assertFalse(GroupHiddenMembers.isHidden(GROUP, K1));
        GroupHiddenMembers.awaitWritesForTest();
        assertEquals(Collections.emptyList(), ran);
        TrifaToxService.orma = db;
        assertTrue(GroupHiddenMembers.holdsUntilRead(() -> ran.add("of this profile")));
        db.globalsReadsFail = false;
        // The list reads again by itself, after the pause, and what waited runs then.
        await("what waited never ran", () -> !ran.isEmpty());
        GroupHiddenMembers.awaitWritesForTest();
        assertEquals(Collections.singletonList("of this profile"), ran);
        assertFalse(GroupHiddenMembers.holdsUntilRead(() -> ran.add("once it reads")));
    }

    @Test
    public void a_notification_of_a_text_waits_for_the_list_and_goes_only_if_its_author_is_not_hidden()
            throws Exception
    {
        HelperGeneric.set_g_opts(KEY, line(K1));
        db.globalsReadsFail = true;
        final List<String> posted = new CopyOnWriteArrayList<>();
        GroupHiddenMembers.notifyUnlessHidden(GROUP, K1, () -> posted.add("of a member hidden"));
        GroupHiddenMembers.notifyUnlessHidden(GROUP, K2, () -> posted.add("of a member shown"));
        assertEquals("nothing posted while the list does not read", Collections.emptyList(), posted);
        db.globalsReadsFail = false;
        await("the notification of a member shown never went", () -> !posted.isEmpty());
        GroupHiddenMembers.awaitWritesForTest();
        assertEquals(Collections.singletonList("of a member shown"), posted);
    }

    @Test
    public void the_texts_of_a_member_hidden_that_came_meanwhile_are_kept_read_once_the_list_reads() throws Exception
    {
        // Members of this test alone: the lists of the tests before it, of other members, may still be drawn again
        // late, by threads of their own, in the profile open now.
        HelperGeneric.set_g_opts(KEY, line(K4));
        final long first = text(K4, "one");
        final long second = text(K4, "two");
        final long shown = text(K5, "three");
        final List<String> heard = new CopyOnWriteArrayList<>();
        final GroupHiddenMembers.Listener listener = (groupId, memberKey, hidden) -> {
            if (K4.equals(memberKey))
            {
                heard.add(groupId);
            }
        };
        GroupHiddenMembers.addListener(listener);
        try
        {
            db.globalsReadsFail = true;
            assertFalse(GroupHiddenMembers.isHidden(GROUP, K4));
            db.globalsReadsFail = false;
            await("the texts of the member hidden stay unread", () -> !unread(first) && !unread(second));
            assertTrue("the text of a member shown stays unread", unread(shown));
            await("what shows the list never heard", () -> {
                shadowOf(Looper.getMainLooper()).idle();
                return !heard.isEmpty();
            });
            GroupHiddenMembers.awaitWritesForTest();
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals("once for the group", Collections.singletonList(GROUP), heard);
        }
        finally
        {
            GroupHiddenMembers.removeListener(listener);
        }
    }

    @Test
    public void a_list_this_version_cannot_read_stays_and_is_set_aside_before_hide_writes_over_it() throws Exception
    {
        final String later = line(K1) + "\n" + line(K2) + ":muted";
        HelperGeneric.set_g_opts(KEY, later);
        assertTrue("what it reads shows", GroupHiddenMembers.isHidden(GROUP, K1));
        GroupHiddenMembers.awaitWritesForTest();
        assertEquals("a read writes nothing", later, row(KEY));
        assertEquals(Collections.emptyList(), keptAside(KEY));
        assertEquals(GroupHiddenMembers.Changed.CHANGED, GroupHiddenMembers.setHiddenByThePerson(GROUP, K3, true));
        GroupHiddenMembers.awaitWritesForTest();
        assertEquals(line(K1) + "\n" + line(K3), row(KEY));
        assertEquals(Collections.singletonList(later), keptAside(KEY));
    }

    @Test
    public void a_backup_fails_while_the_list_does_not_read() throws Exception
    {
        HelperGeneric.set_g_opts(KEY, line(K1));
        db.globalsReadsFail = true;
        try
        {
            GroupHiddenMembers.keysInOrFail(GROUP);
            fail("a backup that says nobody is hidden");
        }
        catch (HelperGeneric.GOptsUnread expected)
        {
            // The backup fails, as one that cannot be written does.
        }
        db.globalsReadsFail = false;
        assertEquals(Collections.singleton(K1), GroupHiddenMembers.keysInOrFail(GROUP));
    }
}
