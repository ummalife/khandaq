package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.util.ReflectionHelpers;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (UX-1, NET-01, head-and-field "Our own node is off or connecting"): Send lets nothing go to a person while our
 * own node is not online. toxcore keeps a friend's link for up to 32 seconds after the network goes, and took a text
 * with a message id into a connection that was gone: it showed as sent under "No network". The text waits on the phone
 * as one to a person who is offline does, with no message id, and the delivery watchdog sends it within a tick of our
 * node coming back, after the texts toxcore took before, in their order; a resend that comes due meanwhile sends
 * nothing and spends no attempt. The rule of iOS (OwnNodeSendTests) and of the desktop (FriendMessageDispatcher).
 *
 * <p>The paths run as they are, their database in memory; toxcore is the stand-in {@link Tox}: PersonA, whose link it
 * still counts direct, and the texts it took.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {OwnNodePersonSendTest.Tox.class})
public class OwnNodePersonSendTest
{
    private static final long PERSON_A = 7L;
    private static final String PERSON_A_KEY = "0E7A0E7A0E7A0E7A0E7A0E7A0E7A0E7A0E7A0E7A0E7A0E7A0E7A0E7A0E7A0E7A";
    private static final String HASH = "5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A";
    private static final int UDP = ToxVars.TOX_CONNECTION.TOX_CONNECTION_UDP.value;
    private static final int NONE = ToxVars.TOX_CONNECTION.TOX_CONNECTION_NONE.value;

    private InMemoryOrma db;
    private int appSelfConnection;
    private boolean appStarted;
    private boolean appInternet;

    @Before
    public void setUp()
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        appSelfConnection = TRIFAGlobals.global_self_connection_status;
        appStarted = TrifaToxService.is_tox_started;
        appInternet = TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY;
        TRIFAGlobals.global_self_connection_status = UDP;
        TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY = true;
        TrifaToxService.is_tox_started = true;
        MainActivity.cache_pubkey_fnum.clear();
        MainActivity.cache_fnum_pubkey.clear();
        Tox.reset();

        final FriendList personA = new FriendList();
        personA.tox_public_key_string = PERSON_A_KEY;
        personA.name = "Ample";
        personA.TOX_CONNECTION = UDP;
        personA.TOX_CONNECTION_real = UDP;
        personA.TOX_CONNECTION_on_off = 1;
        personA.msgv3_capability = 1;
        personA.capabilities = ToxVars.TOX_CAPABILITY_MSGV3;
        personA.is_relay = false;
        db.insertIntoFriendList(personA);
        // The ticks of other tests saw our node as they left it.
        MessageDeliveryWatchdog.tick();
    }

    @After
    public void tearDown()
    {
        TRIFAGlobals.global_self_connection_status = appSelfConnection;
        TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY = appInternet;
        MessageDeliveryWatchdog.tick();
        TrifaToxService.is_tox_started = appStarted;
        TrifaToxService.orma = null;
        MainActivity.cache_pubkey_fnum.clear();
        MainActivity.cache_fnum_pubkey.clear();
        Tox.reset();
    }

    @Test
    public void a_text_waits_with_no_message_id_while_our_node_is_not_online_and_goes_within_a_tick_of_its_return()
    {
        // A text toxcore took a minute ago, before the network went: its receipt never came.
        final long earlier = keep("Is the lesson at five?", 41L, HASH, System.currentTimeMillis() - 60_000L);

        TRIFAGlobals.global_self_connection_status = NONE;
        MessageDeliveryWatchdog.tick();
        // toxcore still counts her link: only our own node says that nothing gets through.
        final MainActivity.send_message_result result = HelperGeneric.tox_friend_send_message_wrapper(
                PERSON_A_KEY, 0, "Salam", System.currentTimeMillis() / 1000L);
        assertEquals(-3L, result.msg_num);
        assertEquals("", result.msg_hash_v3_hex);
        assertTrue("toxcore took a text while our own node was not online", Tox.texts().isEmpty());
        final long waiting = keep("Salam", -1L, "", System.currentTimeMillis());

        // The watchdog's ticks, and the rounds of the queue and of the resends, send nothing while it is off, and
        // spend no attempt on the text whose receipt is due.
        MessageDeliveryWatchdog.tick();
        MessageDeliveryWatchdog.tick();
        TrifaToxService.resend_unsent_text_messages();
        TrifaToxService.resend_v3_messages(null);
        TrifaToxService.resend_old_messages(null);
        assertEquals(Collections.emptyList(), Tox.texts());
        assertEquals(0, row(earlier).send_retries);
        assertEquals(1, row(earlier).resend_count);
        assertEquals(41L, row(earlier).message_id);
        assertEquals(-1L, row(waiting).message_id);

        // Our node is back, her link never dropped for toxcore: the next tick sends the text toxcore took, then the
        // one that waited here.
        TRIFAGlobals.global_self_connection_status = UDP;
        MessageDeliveryWatchdog.tick();
        assertEquals(Arrays.asList("Is the lesson at five?", "Salam"), Tox.texts());
        assertTrue(row(waiting).message_id >= 0L);
        assertEquals(1, row(earlier).send_retries);

        // Once: the next tick does not send the text that went again.
        MessageDeliveryWatchdog.tick();
        assertEquals(1, Collections.frequency(Tox.texts(), "Salam"));
    }

    @Test
    public void a_resend_spends_no_attempt_while_our_node_is_not_online()
    {
        final long earlier = keep("Is the lesson at five?", 41L, HASH, System.currentTimeMillis() - 60_000L);
        TRIFAGlobals.global_self_connection_status = NONE;
        assertFalse(HelperGeneric.tox_friend_resend_msgv3_wrapper(row(earlier)));
        assertEquals(1, row(earlier).resend_count);
        assertEquals(41L, row(earlier).message_id);
        assertTrue(Tox.texts().isEmpty());

        TRIFAGlobals.global_self_connection_status = UDP;
        assertTrue(HelperGeneric.tox_friend_resend_msgv3_wrapper(row(earlier)));
        assertEquals(Collections.singletonList("Is the lesson at five?"), Tox.texts());
    }

    @Test
    public void a_network_android_lost_holds_the_text_too()
    {
        // toxcore still says UDP, Android lost its network with no other to take its place: our node is offline, as
        // the Network screen says.
        ReflectionHelpers.setStaticField(NetworkConnectivityMonitor.class, "defaultNetworkLost", true);
        try
        {
            assertEquals(-3L, HelperGeneric.tox_friend_send_message_wrapper(
                    PERSON_A_KEY, 0, "Salam", System.currentTimeMillis() / 1000L).msg_num);
            assertTrue(Tox.texts().isEmpty());
        }
        finally
        {
            ReflectionHelpers.setStaticField(NetworkConnectivityMonitor.class, "defaultNetworkLost", false);
        }
        assertTrue(HelperFriend.is_dm_message_send_success(HelperGeneric.tox_friend_send_message_wrapper(
                PERSON_A_KEY, 0, "Salam", System.currentTimeMillis() / 1000L).msg_num));
        assertEquals(Collections.singletonList("Salam"), Tox.texts());
    }

    @Test
    public void her_row_and_her_chat_count_what_waits_for_her_in_transit_while_our_node_is_not_online()
    {
        final long taken = keep("Is the lesson at five?", 41L, HASH, System.currentTimeMillis() - 60_000L);
        final FriendList personA = HelperFriend.main_get_friend(PERSON_A_KEY);
        assertEquals(AirModel.Reach.Kind.DIRECT, AirRepository.friendReachNow(personA).kind);
        assertEquals(AirModel.Delivery.SENT,
                     AirRepository.directDelivery(row(taken), AirRepository.friendReachNow(personA).isLive()));
        assertEquals(0, AirRepository.friendReachNow(personA).messagesInTransit(1));

        TRIFAGlobals.global_self_connection_status = NONE;
        final AirModel.Reach reach = AirRepository.friendReachNow(personA);
        assertEquals(AirModel.Reach.Kind.OWN_NODE, reach.kind);
        assertEquals(AirModel.Delivery.TRANSIT, AirRepository.directDelivery(row(taken), reach.isLive()));
        assertEquals(1, reach.messagesInTransit(1));
        assertTrue(AirRepository.isWaitingDirectText(row(taken)));
    }

    /**
     * What the paths above do not run on their own: our node seen by toxcore's self connection and Android's network
     * (as for the groups' queues), the msgV2 resends, a friend woken as one who is offline while our node is not online,
     * and the open chat's "online in a group" while it is not.
     */
    @Test
    public void the_rest_of_the_paths_hold_a_person_s_text_while_our_node_is_not_online() throws Exception
    {
        final String helper = code("HelperGroup.java");
        for (final String observe : new String[]{"static void observe_own_node()",
                                                 "static void observe_own_node(final int tox_connection)"})
        {
            final String body = between(helper, observe, "}");
            assertTrue(observe, body.contains("group_resend_settle.observe(online, group_resend_clock.getAsLong());"));
            assertTrue(observe, body.contains("MessageDeliveryWatchdog.own_node_seen(online);"));
        }

        final String watchdog = code("MessageDeliveryWatchdog.java");
        final String tick = between(watchdog, "static void tick()", "private static void flush_all_pending_group_messages()");
        final int online = tick.indexOf("if (HelperGroup.own_node_online_now())");
        assertTrue(online > tick.indexOf("if (!is_tox_started)"));
        final int direct = tick.indexOf("watch_undelivered_direct_messages();");
        final int back = tick.indexOf("if (own_node_was_away.getAndSet(false))");
        assertTrue(direct > online && back > direct);
        assertTrue(tick.indexOf("TrifaToxService.resend_unsent_text_messages();") > back);
        assertEquals(direct, tick.lastIndexOf("watch_undelivered_direct_messages();"));
        final String seen = between(watchdog, "static void own_node_seen(final boolean online)", "\n    }\n");
        assertTrue(seen.contains("own_node_was_away.set(true);"));
        assertTrue(seen.contains("TrifaToxService.outbox_gate.wake();"));

        final String service = code("TrifaToxService.java");
        final String v2 = between(service, "static void resend_v2_messages(boolean at_relay)", "orma.selectFromMessage()");
        assertTrue(v2.contains("if (!HelperGroup.own_node_online_now())"));
        assertTrue(v2.contains("return;"));
        final String unsent = between(service, "static void resend_unsent_text_messages()", "synchronized (AirChatPanel.UNSENT_LOCK)");
        final int own = unsent.indexOf("final boolean own_node_online = HelperGroup.own_node_online_now();");
        assertTrue(own > 0);
        assertTrue(unsent.indexOf("if (!own_node_online\n                    || is_friend_online_real(") > own);

        final String generic = code("HelperGeneric.java");
        // KHANDAQ (task 31, the audit of MSG-34, 2f): the wrapper that sends, which takes the row a text waited in.
        final String send = between(generic, "final boolean may_wake, final String preset_msgv3_id, final long row_id)",
                                    "if (peer_supports_msgv2(f) && !peer_supports_msgv3(f))");
        // Saved Messages stay on the device: they go before our node is asked.
        assertTrue(send.indexOf("if (!HelperGroup.own_node_online_now())")
                   > send.indexOf("FavoritesChatHelper.isFavoritesChat(friend_pubkey)"));

        final String panel = code("AirChatPanel.java");
        final String groupSeen = between(panel, "private static String readGroupSeen(", "try");
        assertTrue(groupSeen.contains("reach.kind == AirModel.Reach.Kind.OWN_NODE"));
    }

    private static String code(final String name) throws java.io.IOException
    {
        return AntispamOnRequestTest.code(new String(java.nio.file.Files.readAllBytes(
                new java.io.File("src/main/java/com/zoffcc/applications/trifa/" + name).toPath()),
                                                     java.nio.charset.StandardCharsets.UTF_8));
    }

    private static String between(final String source, final String from, final String to)
    {
        final int start = source.indexOf(from);
        assertTrue(from, start >= 0);
        final int stop = source.indexOf(to, start + from.length());
        assertTrue(to, stop > start);
        return source.substring(start, stop);
    }

    /** Our text to PersonA as the chat writes it: {@code messageId} -1 while it waits, toxcore's number once it took it. */
    private long keep(final String text, final long messageId, final String hash, final long sentMs)
    {
        final Message m = new Message();
        m.tox_friendpubkey = PERSON_A_KEY;
        m.direction = 1;
        m.TOX_MESSAGE_TYPE = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.read = false;
        m.is_new = false;
        m.text = text;
        m.sent_timestamp = sentMs;
        m.rcvd_timestamp = 0L;
        m.msg_version = 0;
        m.message_id = messageId;
        m.resend_count = messageId >= 0L ? 1 : 0;
        m.send_retries = 0;
        m.sent_push = 1;
        m.msg_idv3_hash = hash;
        m.msg_id_hash = "";
        m.raw_msgv2_bytes = "";
        return db.insertIntoMessage(m);
    }

    private Message row(final long id)
    {
        for (final Message m : db.messages.all())
        {
            if (m.id == id)
            {
                return m;
            }
        }
        throw new AssertionError("no message " + id);
    }

    /** toxcore: PersonA, whose link it counts direct, and the texts it took, in order. */
    @Implements(value = MainActivity.class, isInAndroidSdk = false)
    public static class Tox
    {
        private static final List<String> TEXTS = new CopyOnWriteArrayList<>();
        private static final AtomicLong NEXT_MESSAGE_ID = new AtomicLong(100L);

        static void reset()
        {
            TEXTS.clear();
            NEXT_MESSAGE_ID.set(100L);
        }

        static List<String> texts()
        {
            return new ArrayList<>(TEXTS);
        }

        @Implementation
        protected static long tox_friend_by_public_key(final String friend_public_key_string)
        {
            return PERSON_A_KEY.equalsIgnoreCase(friend_public_key_string) ? PERSON_A : -1L;
        }

        @Implementation
        protected static String tox_friend_get_public_key(final long friend_number)
        {
            return friend_number == PERSON_A ? PERSON_A_KEY : null;
        }

        @Implementation
        protected static int tox_friend_get_connection_status(final long friend_number)
        {
            return friend_number == PERSON_A ? UDP : NONE;
        }

        @Implementation
        protected static int tox_messagev3_get_new_message_id(final ByteBuffer hash_buffer)
        {
            for (int i = 0; i < hash_buffer.capacity(); i++)
            {
                hash_buffer.put(i, (byte) (0x30 + (NEXT_MESSAGE_ID.get() % 10)));
            }
            return 0;
        }

        @Implementation
        protected static long tox_messagev3_friend_send_message(final long friendnum, final int a_TOX_MESSAGE_TYPE,
                                                                final String message, final ByteBuffer mag_hash,
                                                                final long timestamp)
        {
            if (friendnum != PERSON_A)
            {
                return -1L;
            }
            TEXTS.add(message);
            return NEXT_MESSAGE_ID.getAndIncrement();
        }

        @Implementation
        protected static long tox_friend_send_message(final long friendnum, final int a_TOX_MESSAGE_TYPE,
                                                      final String message)
        {
            if (friendnum != PERSON_A)
            {
                return -1L;
            }
            TEXTS.add(message);
            return NEXT_MESSAGE_ID.getAndIncrement();
        }
    }
}
