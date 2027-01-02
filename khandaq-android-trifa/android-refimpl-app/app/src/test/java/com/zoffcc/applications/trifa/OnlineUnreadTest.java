package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.OrmaDatabase;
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
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): who sees whom online (OnlineAsks), when a read of what the profile keeps of
 * it does not go through. It is never taken for "everyone, and nobody asks": nothing is kept for it, and the next
 * read reads again, one not asked for by the person once the pause after it is over. Meanwhile nobody is shown online
 * and no packet goes; the choice in Settings reads again at once and is refused while it still does not read; what a
 * contact or a member says, and a profile that came from a file, wait and are kept once it reads, when everybody is
 * told the setting again. A setting this version cannot read counts as Nobody and goes aside before a choice writes
 * over it. A backup fails while it does not read.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class OnlineUnreadTest
{
    private static final int UDP = ToxVars.TOX_CONNECTION.TOX_CONNECTION_UDP.value;
    private static final String KEY = "C1".repeat(32);
    private static final String OTHER = "D2".repeat(32);
    private static final String GROUP = "e3".repeat(32);
    private static final String MEMBER = "F4".repeat(32);
    private static final long FRIEND = 6L;

    private final List<byte[]> toContact = new CopyOnWriteArrayList<>();
    private final AtomicInteger everybody = new AtomicInteger();

    private InMemoryOrma db;
    private OrmaDatabase ormaBefore;
    private long pauseWas;
    private GroupMessageTombstones.Rows rowsBefore;
    private OnlineAsks.Scan scanBefore;
    private OnlineAsks.Members membersBefore;
    private Supplier<Object> profileBefore;
    private Executor writerBefore;
    private OnlineAsks.Shown shownBefore;
    private ContactIds.Friends friendsBefore;
    private OnlineAskSender.Groups groupsBefore;
    private OnlineAskSender.Later laterBefore;

    @Before
    public void standIn()
    {
        pauseWas = HelperGeneric.g_opts_unread_pause_ms;
        // No pause, so that no read here waits on the clock; the pause has a test of its own.
        HelperGeneric.g_opts_unread_pause_ms = 0L;
        ormaBefore = TrifaToxService.orma;
        rowsBefore = OnlineAsks.ROWS;
        scanBefore = OnlineAsks.SCAN;
        membersBefore = OnlineAsks.MEMBERS;
        profileBefore = OnlineAsks.PROFILE;
        writerBefore = OnlineAsks.WRITER;
        shownBefore = OnlineAsks.SHOWN;
        friendsBefore = OnlineAskSender.FRIENDS;
        groupsBefore = OnlineAskSender.GROUPS;
        laterBefore = OnlineAskSender.LATER;

        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        // The profile's own rows, read and written as the app does; toxcore and the screens stood in for.
        OnlineAsks.MEMBERS = (groupId, memberKey) -> true;
        OnlineAsks.WRITER = Runnable::run;
        OnlineAsks.SHOWN = new OnlineAsks.Shown()
        {
            @Override
            void everybody()
            {
                everybody.incrementAndGet();
            }

            @Override
            void contact(final String contactKey)
            {
            }

            @Override
            void member(final String groupId)
            {
            }
        };
        OnlineAskSender.FRIENDS = new ContactIds.Friends()
        {
            @Override
            public String ownAddress()
            {
                return null;
            }

            @Override
            public long[] friends()
            {
                return new long[]{FRIEND};
            }

            @Override
            public int connection(final long friendNumber)
            {
                return UDP;
            }

            @Override
            public String keyOf(final long friendNumber)
            {
                return KEY;
            }

            @Override
            public boolean isRelay(final String friendKey)
            {
                return false;
            }

            @Override
            public boolean send(final long friendNumber, final byte[] packet)
            {
                toContact.add(packet);
                return true;
            }
        };
        OnlineAskSender.GROUPS = new OnlineAskSender.Groups()
        {
            @Override
            public List<Long> connected()
            {
                return Collections.emptyList();
            }

            @Override
            public boolean observer(final long groupNumber)
            {
                return false;
            }

            @Override
            public boolean toMember(final long groupNumber, final long peerId, final byte[] packet)
            {
                return true;
            }

            @Override
            public boolean toAll(final long groupNumber, final byte[] packet)
            {
                return true;
            }
        };
        OnlineAskSender.LATER = next -> {
        };
    }

    @After
    public void putBack()
    {
        db.globalsReadsFail = false;
        db.failingGlobals.clear();
        TrifaToxService.orma = ormaBefore;
        OnlineAsks.ROWS = rowsBefore;
        OnlineAsks.SCAN = scanBefore;
        OnlineAsks.MEMBERS = membersBefore;
        OnlineAsks.PROFILE = profileBefore;
        OnlineAsks.WRITER = writerBefore;
        OnlineAsks.SHOWN = shownBefore;
        OnlineAskSender.FRIENDS = friendsBefore;
        OnlineAskSender.GROUPS = groupsBefore;
        OnlineAskSender.LATER = laterBefore;
        HelperGeneric.g_opts_unread_pause_ms = pauseWas;
    }

    private void store(final String key, final String value)
    {
        final TRIFADatabaseGlobalsNew row = new TRIFADatabaseGlobalsNew();
        row.key = key;
        row.value = value;
        db.insertIntoTRIFADatabaseGlobalsNew(row);
    }

    /** What the table holds for {@code key}, past the switch that fails reads. */
    private String stored(final String key)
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
    public void a_read_that_fails_is_never_kept_for_everyone_and_nobody_who_asks()
    {
        store(OnlineAsks.SETTING_ROW, OnlineSeenBy.NOBODY.value);
        store(OnlineAsks.CONTACT_ROW + KEY, "1");
        db.globalsReadsFail = true;
        assertNull("nothing goes while it does not read", OnlineAsks.told());
        db.globalsReadsFail = false;
        assertEquals("read again, not kept as everyone", OnlineSeenBy.NOBODY, OnlineAsks.setting());
        assertEquals(OnlineSeenBy.NOBODY, OnlineAsks.told());
        assertTrue(OnlineAsks.contactAsks(KEY));
        assertFalse(OnlineAsks.contactAsks(OTHER));
    }

    @Test
    public void nobody_is_shown_online_while_what_the_profile_keeps_does_not_read() throws Exception
    {
        db.globalsReadsFail = true;
        assertTrue(OnlineAsks.contactAsks(OTHER));
        assertTrue(OnlineAsks.memberAsks(GROUP, MEMBER));
        assertTrue(OnlineAsks.anybodyAsks());
        db.globalsReadsFail = false;
        await("still nobody shown once it reads", () -> !OnlineAsks.contactAsks(OTHER));
        assertFalse(OnlineAsks.memberAsks(GROUP, MEMBER));
        assertFalse(OnlineAsks.anybodyAsks());
    }

    @Test
    public void the_choice_in_settings_reads_again_and_is_refused_while_it_does_not_read()
    {
        store(OnlineAsks.SETTING_ROW, OnlineSeenBy.CONTACTS.value);
        db.globalsReadsFail = true;
        assertFalse(OnlineAsks.readsNow());
        assertFalse(OnlineAsks.choose(OnlineSeenBy.EVERYONE));
        assertFalse(OnlineAsks.choose(OnlineSeenBy.NOBODY));
        assertEquals(OnlineSeenBy.CONTACTS.value, stored(OnlineAsks.SETTING_ROW));
        db.globalsReadsFail = false;
        assertTrue(OnlineAsks.readsNow());
        assertEquals(OnlineSeenBy.CONTACTS, OnlineAsks.setting());
        assertTrue(OnlineAsks.choose(OnlineSeenBy.NOBODY));
        assertEquals(OnlineSeenBy.NOBODY.value, stored(OnlineAsks.SETTING_ROW));
    }

    @Test
    public void what_a_contact_or_a_member_says_waits_and_is_kept_once_it_reads() throws Exception
    {
        store(OnlineAsks.CONTACT_ROW + KEY, "1");
        db.globalsReadsFail = true;
        OnlineAsks.contactSaid(OTHER, true);
        OnlineAsks.contactGone(KEY);
        OnlineAsks.memberSaid(GROUP, MEMBER, true);
        assertNull("nothing written while it does not read", stored(OnlineAsks.CONTACT_ROW + OTHER));
        assertEquals("1", stored(OnlineAsks.CONTACT_ROW + KEY));
        assertNull(stored(OnlineAsks.MEMBER_ROW + GROUP + ":" + MEMBER));
        db.globalsReadsFail = false;
        // It reads again by itself, after the pause, and what waited is done then, in its order.
        await("what waited was never kept", () -> "1".equals(stored(OnlineAsks.CONTACT_ROW + OTHER))
                                                  && stored(OnlineAsks.CONTACT_ROW + KEY) == null
                                                  && "1".equals(stored(OnlineAsks.MEMBER_ROW + GROUP + ":" + MEMBER)));
        assertTrue(OnlineAsks.contactAsks(OTHER));
        assertFalse(OnlineAsks.contactAsks(KEY));
        assertTrue(OnlineAsks.memberAsks(GROUP, MEMBER));
    }

    @Test
    public void everybody_is_told_the_setting_again_once_it_reads() throws Exception
    {
        store(OnlineAsks.SETTING_ROW, OnlineSeenBy.NOBODY.value);
        db.globalsReadsFail = true;
        // A contact comes online meanwhile: nothing goes to them.
        OnlineAskSender.onConnectionChanged(FRIEND, KEY, ToxVars.TOX_CONNECTION.TOX_CONNECTION_NONE.value, UDP);
        assertEquals(Collections.emptyList(), toContact);
        db.globalsReadsFail = false;
        await("the contact was never told", () -> OnlineAsks.told() != null && !toContact.isEmpty());
        assertArrayEquals(OnlineSeenBy.NOBODY.contactPacket(), toContact.get(0));
        assertTrue("what shows presence draws it again", everybody.get() > 0);
    }

    @Test
    public void a_profile_that_came_from_a_file_while_it_does_not_read_waits_for_the_read() throws Exception
    {
        store(OnlineAsks.SETTING_ROW, OnlineSeenBy.CONTACTS.value);
        store(OnlineAsks.CONTACT_ROW + KEY, "1");
        db.globalsReadsFail = true;
        OnlineAsks.profileImported();
        assertEquals("nothing written over it", OnlineSeenBy.CONTACTS.value, stored(OnlineAsks.SETTING_ROW));
        assertEquals("1", stored(OnlineAsks.CONTACT_ROW + KEY));
        db.globalsReadsFail = false;
        await("the import never took place", () -> stored(OnlineAsks.CONTACT_ROW + KEY) == null);
        assertEquals(OnlineSeenBy.CONTACTS.value, stored(OnlineAsks.SETTING_ROW));
        assertEquals(OnlineSeenBy.CONTACTS, OnlineAsks.told());
    }

    @Test
    public void a_setting_this_version_cannot_read_counts_as_nobody_and_goes_aside_before_a_choice()
    {
        final String later = "contacts_of_contacts";
        store(OnlineAsks.SETTING_ROW, later);
        assertEquals(OnlineSeenBy.NOBODY, OnlineAsks.setting());
        assertEquals(OnlineSeenBy.NOBODY, OnlineAsks.told());
        assertEquals("a read writes nothing", later, stored(OnlineAsks.SETTING_ROW));
        assertEquals(Collections.emptyList(), keptAside(OnlineAsks.SETTING_ROW));
        assertTrue(OnlineAsks.choose(OnlineSeenBy.EVERYONE));
        assertEquals(OnlineSeenBy.EVERYONE.value, stored(OnlineAsks.SETTING_ROW));
        assertEquals(Collections.singletonList(later), keptAside(OnlineAsks.SETTING_ROW));
    }

    @Test
    public void a_read_not_asked_for_by_the_person_waits_out_the_pause_and_settings_read_at_once()
    {
        HelperGeneric.g_opts_unread_pause_ms = 600_000L;
        store(OnlineAsks.SETTING_ROW, OnlineSeenBy.CONTACTS.value);
        db.globalsReadsFail = true;
        assertTrue(OnlineAsks.contactAsks(OTHER));
        db.globalsReadsFail = false;
        assertTrue("within the pause, not read again", OnlineAsks.contactAsks(OTHER));
        assertTrue("the person's tap reads at once", OnlineAsks.readsNow());
        assertEquals(OnlineSeenBy.CONTACTS, OnlineAsks.setting());
        assertFalse(OnlineAsks.contactAsks(OTHER));
    }

    @Test
    public void a_backup_fails_while_what_the_profile_keeps_does_not_read() throws Exception
    {
        store(OnlineAsks.SETTING_ROW, OnlineSeenBy.NOBODY.value);
        db.globalsReadsFail = true;
        try
        {
            OnlineAsks.toldOrFail();
            fail("a backup that says the setting was never changed");
        }
        catch (HelperGeneric.GOptsUnread expected)
        {
            // The backup fails, as one that cannot be written does.
        }
        db.globalsReadsFail = false;
        assertEquals(OnlineSeenBy.NOBODY, OnlineAsks.toldOrFail());
    }
}
