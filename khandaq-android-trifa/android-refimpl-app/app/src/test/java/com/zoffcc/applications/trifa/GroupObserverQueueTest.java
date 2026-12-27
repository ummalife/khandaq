package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 50, MSG-44): the queue of our texts to the groups where we are an observer. toxcore takes no text of
 * an observer, and its answer comes as a failure to send, which the sender tries twice more and answers as a wait: a
 * text of ours that waited when we were made an observer waits on, as for a group not connected. While the group is
 * connected the pass tries it on toxcore no more, the outbox gate counts the group as no work, and a change of our
 * role to one that writes runs the pass at once. The delivery watchdog and the gate read the groups that wait in
 * rounds of 20 rows past the groups found, so the texts of one group hide no other; with fewer than 20 waiting, they
 * read them once. Tox below stands in for toxcore, as GroupOwnOldTextsTest.Tox does, with our role in the group, its
 * connection and its reconnects; another group is one toxcore does not know. The watchdog asks no sync of the history
 * of a group where we are an observer, and a sync of the moderation list or of the sanctions, toxcore's event that
 * names no peer, runs the pass once our role writes again.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupObserverQueueTest.Tox.class})
public class GroupObserverQueueTest
{
    private static final long PERSON_A = 3L;
    private static final long DANA = 4L;
    private static final String SELF_KEY = key("5E");
    private static final String PERSON_A_KEY = key("A1");
    private static final String DANA_KEY = key("D4");
    private static final String PENDING = HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX;
    private static final int PRIVATE = ToxVars.TOX_GROUP_PRIVACY_STATE.TOX_GROUP_PRIVACY_STATE_PRIVATE.value;
    /**
     * A group toxcore does not know: its number is -1, and nobody is in it for toxcore. Its id is in lower case, as the
     * app writes the ids of groups (HelperGeneric.bytes_to_hex) and its passes read them.
     */
    private static final String OTHER = key("0d");
    /** The caches of the paths are per group: every test has a group of its own. */
    private static final AtomicInteger GROUPS = new AtomicInteger();
    /** toxcore gives a group a new number at every join. */
    private static final AtomicLong GROUP_NUMBERS = new AtomicLong(900L);

    private InMemoryOrma db;
    private Wire wire;
    private int appSelfConnection;
    private boolean appStarted;
    private java.util.concurrent.Executor appWriter;
    private GroupResendSettle appSettle;
    private java.util.function.LongSupplier appClock;
    private java.util.function.BiConsumer<String, Long> appLook;
    /** The group toxcore knows, connected, with PersonA and Dana in it besides us. */
    private String group;
    /** A time a minute ago, from which the tests date their rows. */
    private long start;

    @Before
    public void setUp()
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        appWriter = OwnSentLedger.writer;
        OwnSentLedger.writer = Runnable::run;
        OwnSentLedger.forgetRead();
        // Our own node online, directly, all along (HelperGroup.own_node_group_wait_ms).
        appSelfConnection = TRIFAGlobals.global_self_connection_status;
        TRIFAGlobals.global_self_connection_status = ToxVars.TOX_CONNECTION.TOX_CONNECTION_UDP.value;
        appSettle = HelperGroup.group_resend_settle;
        appClock = HelperGroup.group_resend_clock;
        appLook = HelperGroup.group_resend_look;
        HelperGroup.group_resend_settle = new GroupResendSettle();
        HelperGroup.group_resend_clock = System::currentTimeMillis;
        HelperGroup.group_resend_look = (key, ms) -> {
        };
        appStarted = TrifaToxService.is_tox_started;
        TrifaToxService.is_tox_started = true;
        wire = new Wire();
        // The test's thread is the main one to Robolectric; the senders of the app run off it.
        GroupWholeSend.useForTest(wire, () -> false, null);

        final byte[] chatId = new byte[32];
        Arrays.fill(chatId, (byte) 0x0B);
        chatId[31] = (byte) GROUPS.incrementAndGet();
        Tox.reset(chatId);
        Tox.join(GROUP_NUMBERS.incrementAndGet(), SELF_KEY);
        Tox.member(PERSON_A, PERSON_A_KEY, "Ample");
        Tox.member(DANA, DANA_KEY, "Dana");
        Tox.role = AirGroupModel.ROLE_USER;
        Tox.connected = true;
        Tox.reconnects.set(0);
        group = HelperGroup.tox_group_by_groupnum__wrapper(Tox.group);
        assertNotNull(group);
        HelperGroup.new_or_updated_group(Tox.group, "", group, PRIVATE);
        wire.names.put(group.toLowerCase(Locale.ROOT), "family");
        wire.names.put(OTHER.toLowerCase(Locale.ROOT), "other");
        start = System.currentTimeMillis() - 60_000L;
    }

    @After
    public void tearDown() throws Exception
    {
        stopTheResyncs();
        waitForThePasses();
        TrifaToxService.is_tox_started = appStarted;
        GroupWholeSend.useForTest(null, null, null);
        TRIFAGlobals.global_self_connection_status = appSelfConnection;
        HelperGroup.group_resend_settle = appSettle;
        HelperGroup.group_resend_clock = appClock;
        HelperGroup.group_resend_look = appLook;
        OwnSentLedger.forgetRead();
        OwnSentLedger.writer = appWriter;
        TrifaToxService.orma = null;
        Tox.role = AirGroupModel.ROLE_USER;
        Tox.connected = true;
        Tox.reset(new byte[32]);
    }

    // ---- the pass ----

    /** While we are an observer in a group that is connected, the pass tries no text of ours on toxcore: it waits. */
    @Test(timeout = 30_000L)
    public void the_pass_tries_no_text_of_ours_on_toxcore_while_we_are_an_observer()
    {
        final GroupMessage muted = insertOwn(group, "Muted", start);
        Tox.role = AirGroupModel.ROLE_OBSERVER;
        wire.waits.add("family");
        HelperGroup.flush_pending_group_messages(group);
        assertEquals(Collections.emptyList(), wire.events);
        assertEquals(PENDING, row(muted.id).message_id_tox);
    }

    /** As before: a group not connected is not asked for our role, and the pass tries what waits in it. */
    @Test(timeout = 30_000L)
    public void a_text_of_an_observer_in_a_group_not_connected_is_tried_as_before()
    {
        insertOwn(group, "Muted", start);
        Tox.role = AirGroupModel.ROLE_OBSERVER;
        Tox.connected = false;
        wire.waits.add("family");
        HelperGroup.flush_pending_group_messages(group);
        assertEquals(Collections.singletonList("family waits Muted"), wire.events);
    }

    // ---- the delivery watchdog ----

    /**
     * 20 texts of ours wait in a group where we are an observer, older than one of another group: the watchdog reads
     * past the 20 to that group, and its text goes; the observer's are not tried.
     */
    @Test(timeout = 30_000L)
    public void the_watchdog_sends_the_text_of_a_group_behind_twenty_texts_of_an_observer() throws Exception
    {
        for (int i = 1; i <= 20; i++)
        {
            insertOwn(group, "Muted " + i, start + i);
        }
        final GroupMessage salam = insertOwn(OTHER, "Salam", start + 100L);
        Tox.role = AirGroupModel.ROLE_OBSERVER;
        wire.waits.add("family");
        watchdog();
        assertEquals(Collections.singletonList("other Salam"), wire.events);
        assertNotEquals(PENDING, row(salam.id).message_id_tox);
    }

    // ---- the outbox gate ----

    /**
     * 40 texts of ours wait in a group the gate cannot count, one toxcore does not know, older than one of a group
     * with members: the gate reads past them, both the rows that wait and those not confirmed, and finds that work.
     */
    @Test(timeout = 30_000L)
    public void the_outbox_gate_finds_work_behind_forty_texts_of_a_group_it_cannot_count()
    {
        for (int i = 1; i <= 40; i++)
        {
            insertOwn(OTHER, "Away " + i, start + i);
        }
        insertOwn(group, "Salam", start + 100L);
        assertTrue("the work of the group behind the 40", HelperGroup.outbox_group_work_pending());
    }

    /** In a group where we are an observer, connected, our texts that wait and those not confirmed are no work. */
    @Test(timeout = 30_000L)
    public void a_group_where_we_are_an_observer_is_no_work_for_the_outbox_gate()
    {
        insertSent(group, "Sent before", start);
        insertOwn(group, "Muted", start + 1L);
        Tox.role = AirGroupModel.ROLE_OBSERVER;
        assertFalse("a group where we are an observer", HelperGroup.outbox_group_work_pending());
        Tox.role = AirGroupModel.ROLE_USER;
        assertTrue("a group where we are a member", HelperGroup.outbox_group_work_pending());
    }

    /** As before: a group not connected is work while someone else is in it, whatever our role. */
    @Test(timeout = 30_000L)
    public void a_group_not_connected_is_work_for_the_outbox_gate_as_before_whatever_our_role()
    {
        insertOwn(group, "Muted", start);
        Tox.role = AirGroupModel.ROLE_OBSERVER;
        Tox.connected = false;
        assertTrue(HelperGroup.outbox_group_work_pending());
    }

    /** The gate stops at the first group with work: one read of the rows that wait, none of those not confirmed. */
    @Test(timeout = 30_000L)
    public void the_outbox_gate_reads_no_further_once_a_group_has_work()
    {
        for (int i = 1; i <= 20; i++)
        {
            insertOwn(group, "Salam " + i, start + i);
        }
        insertOwn(OTHER, "Away", start + 100L);
        db.groupMessageReads.clear();
        assertTrue(HelperGroup.outbox_group_work_pending());
        assertEquals(db.groupMessageReads.toString(), 1, db.groupMessageReads.size());
    }

    /**
     * Fewer than 20 texts wait: one round. The watchdog reads them once, as before, and the gate with no work reads
     * them and those not confirmed once each, as before.
     */
    @Test(timeout = 30_000L)
    public void with_fewer_than_twenty_texts_waiting_the_watchdog_and_the_gate_read_them_once() throws Exception
    {
        for (int i = 1; i <= 3; i++)
        {
            insertOwn(OTHER, "Away " + i, start + i);
        }
        wire.waits.add("other");
        db.groupMessageReads.clear();
        watchdog();
        assertEquals(db.groupMessageReads.toString(), 1, readsOfTheWaiting());
        db.groupMessageReads.clear();
        assertFalse(HelperGroup.outbox_group_work_pending());
        assertEquals(db.groupMessageReads.toString(), 2, db.groupMessageReads.size());
        assertEquals(db.groupMessageReads.toString(), 1, readsOfTheWaiting());
    }

    // ---- a role that writes again ----

    /**
     * A text of ours waits in a group where we are an observer, and toxcore makes us a member again: the text goes at
     * once, with no new text, no reconnection and no look of the outbox.
     */
    @Test(timeout = 30_000L)
    public void an_observer_made_member_again_sends_what_waited_at_once() throws Exception
    {
        // A text that waited while we were an observer; toxcore made us a member, a role that writes, and takes our
        // texts again.
        final GroupMessage waited = insertOwn(group, "Salam", start);
        Tox.role = AirGroupModel.ROLE_USER;
        MainActivity.android_tox_callback_group_moderation_cb_method(
                Tox.group, PERSON_A, MainActivity.tox_group_self_get_peer_id(Tox.group),
                ToxVars.Tox_Group_Mod_Event.TOX_GROUP_MOD_EVENT_USER.value);
        waitForThePasses();
        assertEquals(Collections.singletonList("family Salam"), wire.events);
        assertNotEquals(PENDING, row(waited.id).message_id_tox);
        assertEquals("no reconnection", 0, Tox.reconnects.get());
    }

    /**
     * A text of ours waits in a group where we are an observer, and toxcore syncs the moderation list, which made us a
     * member again: its event names no peer. The text goes at once, as at an event about us.
     */
    @Test(timeout = 30_000L)
    public void an_observer_made_member_again_by_a_sync_of_the_moderation_list_sends_what_waited() throws Exception
    {
        final GroupMessage waited = insertOwn(group, "Salam", start);
        // toxcore updated the roles before its event (update_gc_peer_roles): we are a member.
        Tox.role = AirGroupModel.ROLE_USER;
        MainActivity.android_tox_callback_group_moderation_cb_method(
                Tox.group, TRIFAGlobals.UINT32_MAX_JAVA, TRIFAGlobals.UINT32_MAX_JAVA,
                ToxVars.Tox_Group_Mod_Event.TOX_GROUP_MOD_EVENT_MODERATOR.value);
        waitForThePasses();
        assertEquals(Collections.singletonList("family Salam"), wire.events);
        assertNotEquals(PENDING, row(waited.id).message_id_tox);
        assertEquals("no reconnection", 0, Tox.reconnects.get());
    }

    /** A sync of the sanctions while we are an observer still: no pass, not even a read of what waits. */
    @Test(timeout = 30_000L)
    public void a_sync_of_the_sanctions_while_we_are_an_observer_runs_no_pass() throws Exception
    {
        insertOwn(group, "Muted", start);
        Tox.role = AirGroupModel.ROLE_OBSERVER;
        wire.waits.add("family");
        db.groupMessageReads.clear();
        MainActivity.android_tox_callback_group_moderation_cb_method(
                Tox.group, TRIFAGlobals.UINT32_MAX_JAVA, TRIFAGlobals.UINT32_MAX_JAVA,
                ToxVars.Tox_Group_Mod_Event.TOX_GROUP_MOD_EVENT_OBSERVER.value);
        waitForThePasses();
        assertEquals(Collections.emptyList(), wire.events);
        assertEquals(Collections.emptyList(), db.groupMessageReads);
    }

    // ---- the watchdog's syncs of history ----

    /**
     * Texts of ours not confirmed in a group where we are an observer, one that went and one that waits: the watchdog
     * asks no sync of the group's history, as toxcore takes no packet of it from an observer.
     */
    @Test(timeout = 30_000L)
    public void the_watchdog_asks_no_history_sync_of_a_group_where_we_are_an_observer() throws Exception
    {
        insertSent(group, "Sent before", start);
        insertOwn(group, "Muted", start + 1L);
        Tox.role = AirGroupModel.ROLE_OBSERVER;
        watchTheUnconfirmed();
        assertEquals(Collections.emptyList(), resyncs());
    }

    /** As before: for a text of ours not confirmed in a group where we are a member, the watchdog asks that sync. */
    @Test(timeout = 30_000L)
    public void the_watchdog_asks_a_history_sync_of_a_group_where_we_are_a_member_as_before() throws Exception
    {
        insertSent(group, "Sent before", start);
        watchTheUnconfirmed();
        assertEquals(Collections.singletonList("grp-msg-resync-" + Tox.group), resyncs());
    }

    // ---- helpers ----

    /** One look of the delivery watchdog at the groups' texts that wait (its tick, the part of the groups' queues). */
    private static void watchdog() throws Exception
    {
        final Method flush = MessageDeliveryWatchdog.class.getDeclaredMethod("flush_all_pending_group_messages");
        flush.setAccessible(true);
        flush.invoke(null);
    }

    /** One look of the delivery watchdog at our texts not confirmed in the groups, which asks the syncs of history. */
    private static void watchTheUnconfirmed() throws Exception
    {
        final Method watch = MessageDeliveryWatchdog.class.getDeclaredMethod("watch_undelivered_group_messages");
        watch.setAccessible(true);
        watch.invoke(null);
    }

    /** The syncs of the history of the test's group that run (HelperGroup's threads "grp-msg-resync-"). */
    private static List<String> resyncs()
    {
        final List<String> names = new java.util.ArrayList<>();
        for (final Thread t : Thread.getAllStackTraces().keySet())
        {
            if (t.isAlive() && t.getName().equals("grp-msg-resync-" + Tox.group))
            {
                names.add(t.getName());
            }
        }
        return names;
    }

    /** The syncs of history asked end now: their threads sleep before each serve, and a wake ends them. */
    private static void stopTheResyncs() throws InterruptedException
    {
        for (final Thread t : Thread.getAllStackTraces().keySet())
        {
            if (t.getName().startsWith("grp-msg-resync-"))
            {
                t.interrupt();
                t.join(5_000L);
            }
        }
    }

    /** The reads of the 20 oldest rows of ours that wait, of any group, as the watchdog and the gate read them. */
    private long readsOfTheWaiting()
    {
        return db.groupMessageReads.stream()
                                   .filter(r -> r.startsWith("direction=1 and message_id_tox=" + PENDING)
                                                && r.endsWith("| limit 20"))
                                   .count();
    }

    /** Our own row of text in a group, as the chat writes it: under PENDING while it waits here. */
    private GroupMessage insertOwn(final String groupId, final String text, final long sentTimestamp)
    {
        return insert(groupId, text, sentTimestamp, PENDING);
    }

    /** Our own row of a text that went, under toxcore's id, that no member confirmed yet. */
    private GroupMessage insertSent(final String groupId, final String text, final long sentTimestamp)
    {
        return insert(groupId, text, sentTimestamp, "0A00000F");
    }

    private GroupMessage insert(final String groupId, final String text, final long sentTimestamp,
                                final String messageIdTox)
    {
        final GroupMessage m = new GroupMessage();
        m.is_new = false;
        m.tox_group_peer_pubkey = SELF_KEY;
        m.direction = 1;
        m.TOX_MESSAGE_TYPE = 0;
        m.read = true;
        m.private_message = 0;
        m.group_identifier = groupId;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.sent_timestamp = sentTimestamp;
        m.rcvd_timestamp = sentTimestamp;
        m.text = text;
        m.was_synced = false;
        m.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NONE.value;
        m.message_id_tox = messageIdTox;
        m.id = HelperGroup.insert_into_group_message_db(m, false);
        assertTrue(m.id > 0L);
        return m;
    }

    private GroupMessage row(final long id)
    {
        for (final GroupMessage row : db.groupMessages.all())
        {
            if (row.id == id)
            {
                return row;
            }
        }
        throw new AssertionError("no row " + id);
    }

    /** Until no pass of a queue runs on a thread of its own (HelperGroup's threads "grp-pending-flush-"). */
    private static void waitForThePasses() throws InterruptedException
    {
        waitFor(() -> {
            for (final Thread t : Thread.getAllStackTraces().keySet())
            {
                if (t.isAlive() && t.getName().startsWith("grp-pending-flush-")
                    && !t.getName().equals("grp-pending-flush-delay"))
                {
                    return false;
                }
            }
            return true;
        });
    }

    /** Until it holds, for 20 s at most. */
    private static void waitFor(final BooleanSupplier holds) throws InterruptedException
    {
        final long until = System.currentTimeMillis() + 20_000L;
        while (!holds.getAsBoolean())
        {
            if (System.currentTimeMillis() > until)
            {
                throw new AssertionError("still waiting after 20 s");
            }
            Thread.sleep(10L);
        }
    }

    private static String key(final String hexByte)
    {
        final StringBuilder out = new StringBuilder(64);
        while (out.length() < 64)
        {
            out.append(hexByte);
        }
        return out.toString();
    }

    /**
     * toxcore's side of the sender, by group: the texts it took, and the groups whose texts it answers as a wait, as
     * the sender answers those of an observer after its tries (HelperGroup.send_group_text_message_tries).
     */
    private static final class Wire implements GroupWholeSend.Wire
    {
        final List<String> events = new CopyOnWriteArrayList<>();
        /** The groups by name whose texts wait. */
        final Set<String> waits = ConcurrentHashMap.newKeySet();
        /** The name of each group in the events, by its id in lower case. */
        final Map<String, String> names = new ConcurrentHashMap<>();
        private final AtomicLong ids = new AtomicLong(0x0A000020L);

        @Override
        public long text(final String groupId, final long groupNumber, final String words, final boolean wakes,
                         final Runnable before)
        {
            final String name = names.getOrDefault(groupId.toLowerCase(Locale.ROOT), groupId);
            if (waits.contains(name))
            {
                events.add(name + " waits " + words);
                return HelperGroup.GROUP_SEND_QUEUE_WHEN_UNCONNECTED;
            }
            if (before != null)
            {
                before.run();
            }
            events.add(name + " " + words + (wakes ? " (wakes)" : ""));
            return ids.getAndIncrement();
        }

        @Override
        public byte[] map(final String groupId, final List<String> parts)
        {
            events.add("map " + String.join("|", parts));
            return null;
        }
    }

    /**
     * toxcore as GroupOwnOldTextsTest.Tox has it (one group, its members, what goes out), with our role in the group,
     * whether it is connected, and its reconnects.
     */
    @Implements(value = MainActivity.class, isInAndroidSdk = false)
    public static class Tox extends GroupOwnOldTextsTest.Tox
    {
        static volatile int role = AirGroupModel.ROLE_USER;
        static volatile boolean connected = true;
        static final AtomicInteger reconnects = new AtomicInteger();

        @Implementation
        protected static int tox_group_self_get_role(final long group_number)
        {
            return ((group >= 0L) && (group_number == group)) ? role : -1;
        }

        @Implementation
        protected static int tox_group_is_connected(final long group_number)
        {
            if ((group < 0L) || (group_number != group))
            {
                return TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_ERROR.value;
            }
            return connected ? TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value
                             : TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTING.value;
        }

        @Implementation
        protected static int tox_group_reconnect(final long group_number)
        {
            reconnects.incrementAndGet();
            return 0;
        }
    }
}
