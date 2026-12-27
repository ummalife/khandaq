package com.zoffcc.applications.trifa;

import android.os.Looper;

import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowSystemClock;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static com.zoffcc.applications.trifa.TRIFAGlobals.LAST_ONLINE_TIMSTAMP_ONLINE_NOW;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (PRS-01, docs/DESIGN-online-badge.md section 4): what the lists of people opened outside Air know of the
 * contacts' presence: one query of the contacts, by the rule of Air's rows, off the main thread; read when a list
 * opens, once for several changes in a row and once a minute, and not at all while none is open.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AirContactReachReadTest
{
    private static final int NONE = ToxVars.TOX_CONNECTION.TOX_CONNECTION_NONE.value;
    private static final int TCP = ToxVars.TOX_CONNECTION.TOX_CONNECTION_TCP.value;
    private static final int UDP = ToxVars.TOX_CONNECTION.TOX_CONNECTION_UDP.value;
    private static final String PERSON_A = "A1".repeat(32);
    private static final String PERSON_C = "B2".repeat(32);
    private static final String CARIM = "C3".repeat(32);
    private static final String RELAY = "D4".repeat(32);

    /** Counts the queries of the contacts, and where they are asked. */
    private static final class CountedOrma extends InMemoryOrma
    {
        final AtomicInteger asked = new AtomicInteger();
        final AtomicInteger onMain = new AtomicInteger();

        @Override
        public FriendList selectFromFriendList()
        {
            asked.incrementAndGet();
            if (Thread.currentThread() == Looper.getMainLooper().getThread())
            {
                onMain.incrementAndGet();
            }
            return super.selectFromFriendList();
        }
    }

    private final CountedOrma db = new CountedOrma();
    private final List<AirContactReach> heard = new CopyOnWriteArrayList<>();
    private final Consumer<AirContactReach> list = heard::add;
    private OrmaDatabase ormaBefore;
    private int selfBefore;
    private boolean internetBefore;

    @Before
    public void open()
    {
        ormaBefore = TrifaToxService.orma;
        selfBefore = TRIFAGlobals.global_self_connection_status;
        internetBefore = TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY;
        TrifaToxService.orma = db;
        TRIFAGlobals.global_self_connection_status = UDP;
        TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY = true;
        db.insertIntoFriendList(friend(PERSON_A, UDP, false));
        db.insertIntoFriendList(friend(PERSON_C, TCP, false));
        db.insertIntoFriendList(friend(CARIM, NONE, false));
        db.insertIntoFriendList(friend(RELAY, UDP, true));
    }

    @After
    public void close()
    {
        AirRepository.unwatchReach(list);
        TrifaToxService.orma = ormaBefore;
        TRIFAGlobals.global_self_connection_status = selfBefore;
        TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY = internetBefore;
    }

    @Test
    public void the_contacts_are_read_in_one_query_by_the_rule_of_the_rows()
    {
        final AirContactReach read = AirRepository.contactReach(System.currentTimeMillis());
        assertEquals(1, db.asked.get());
        assertSame(AirModel.Reach.DIRECT, read.of(PERSON_A));
        assertSame(AirModel.Reach.RELAY, read.of(PERSON_C));
        assertEquals(AirModel.Reach.Kind.AWAY, read.of(CARIM).kind);
        assertEquals("a relay is not a contact", AirModel.Reach.AWAY_LONG_AGO, read.of(RELAY));
        assertTrue(read.known());

        TRIFAGlobals.global_self_connection_status = NONE;
        final AirContactReach off = AirRepository.contactReach(System.currentTimeMillis());
        assertFalse(off.known());
        assertEquals(AirModel.Reach.OWN_NODE, off.of(PERSON_A));
        assertEquals(AirModel.Reach.OWN_NODE, off.of(CARIM));
    }

    @Test
    public void a_list_reads_when_it_opens_and_once_for_several_changes_and_a_closed_one_never() throws Exception
    {
        AirRepository.requestRefresh();
        await(Duration.ofSeconds(2), 0);
        assertEquals("no list is open", 0, db.asked.get());

        AirRepository.watchReach(list);
        await(Duration.ZERO, 1);
        assertTrue(heard.get(0).of(PERSON_A).showsOnline());
        assertFalse(heard.get(0).of(CARIM).showsOnline());

        // Carim comes online, and toxcore says it in three calls.
        db.updateFriendList().tox_public_key_stringEq(CARIM).TOX_CONNECTION(UDP).TOX_CONNECTION_on_off(1).execute();
        for (int i = 0; i < 3; i++)
        {
            AirRepository.requestRefresh();
        }
        await(Duration.ofMillis(400L), 2);
        assertNotSame(heard.get(0), heard.get(1));
        assertTrue(heard.get(1).of(CARIM).showsOnline());
        await(Duration.ofSeconds(5), 2);
        assertEquals("one query for each read", 2, db.asked.get());

        // Nothing changes: once a minute, for the words that move with the clock.
        await(Duration.ofSeconds(55), 3);
        assertEquals(3, db.asked.get());
        assertEquals("the contacts asked on the main thread", 0, db.onMain.get());

        AirRepository.unwatchReach(list);
        AirRepository.requestRefresh();
        await(Duration.ofMinutes(3), 3);
        assertEquals(3, db.asked.get());
    }

    /** Lets {@code time} pass, then waits until the list heard {@code reads} reads, and a little more for one too many. */
    private void await(final Duration time, final int reads) throws InterruptedException
    {
        ShadowSystemClock.advanceBy(time);
        for (int i = 0; i < 300 && heard.size() < reads; i++)
        {
            Thread.sleep(10L);
            shadowOf(Looper.getMainLooper()).idle();
        }
        Thread.sleep(100L);
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(reads, heard.size());
    }

    private static FriendList friend(final String key, final int connection, final boolean relay)
    {
        final FriendList friend = new FriendList();
        friend.tox_public_key_string = key;
        friend.TOX_CONNECTION = connection;
        friend.TOX_CONNECTION_real = connection;
        friend.TOX_CONNECTION_on_off = connection == NONE ? 0 : 1;
        friend.is_relay = relay;
        friend.msgv3_capability = 1L;
        friend.last_online_timestamp = connection == NONE ? System.currentTimeMillis() - 900_000L
                                                          : LAST_ONLINE_TIMSTAMP_ONLINE_NOW;
        return friend;
    }
}
