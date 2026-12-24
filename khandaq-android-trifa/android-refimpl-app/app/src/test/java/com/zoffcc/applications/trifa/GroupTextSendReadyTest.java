package com.zoffcc.applications.trifa;

import org.junit.Test;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTING;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_ERROR;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (0.2.56): a group text goes out only when someone gets it.
 *
 * toxcore marks a group CONNECTED on the first sync response, before any other peer is confirmed, and keeps it
 * CONNECTED after every peer has timed out; a group just created is CONNECTED with only its founder. Its send goes
 * to the confirmed peers only and still returns a message id, so a message written then showed as sent and reached
 * nobody, and a private group never synced it later. tox_group_peer_count counts the confirmed peers, us included.
 */
public class GroupTextSendReadyTest
{
    private static final int CONNECTED = TOX_GROUP_CONNECTION_STATUS_CONNECTED.value;
    private static final int CONNECTING = TOX_GROUP_CONNECTION_STATUS_CONNECTING.value;
    private static final int ERROR = TOX_GROUP_CONNECTION_STATUS_ERROR.value;

    @Test
    public void connectedWithAnotherMemberIsReady()
    {
        assertTrue(HelperGroup.is_group_text_send_ready(CONNECTED, 2L));
        assertTrue(HelperGroup.is_group_text_send_ready(CONNECTED, 100L));
    }

    @Test
    public void connectedAloneIsNotReady()
    {
        // The bug: a new group, or one whose other members all timed out, is connected with only us in it.
        assertFalse(HelperGroup.is_group_text_send_ready(CONNECTED, 1L));
        assertFalse(HelperGroup.is_group_text_send_ready(CONNECTED, 0L));
    }

    @Test
    public void aFailedPeerCountIsNotReady()
    {
        // The JNI count: -98 when toxcore refused the query, -99 without Tox or NGC.
        assertFalse(HelperGroup.is_group_text_send_ready(CONNECTED, -98L));
        assertFalse(HelperGroup.is_group_text_send_ready(CONNECTED, -99L));
    }

    @Test
    public void aGroupThatIsNotConnectedIsNeverReady()
    {
        // Peers do not make up for the connection: that path waits, reconnects and retries as before.
        for (final int conn : new int[]{CONNECTING, ERROR})
        {
            assertFalse("conn " + conn, HelperGroup.is_group_text_send_ready(conn, 5L));
        }
        // A raw GC_Conn_State that skipped TOX_GROUP_CONNECTION_STATUS.from_gc_conn_state is not connected either.
        assertFalse(HelperGroup.is_group_text_send_ready(3, 5L));
    }

    @Test
    public void theSendKeepsTheMessageAtOnceWhenNobodyElseIsInTheGroup() throws Exception
    {
        final String helper = AntispamOnRequestTest.code(source("HelperGroup.java"));
        final int send = helper.indexOf("static long send_group_text_message_resilient(");
        assertTrue(send > 0);
        final int end = helper.indexOf("static String group_identifier_short(", send);
        assertTrue(end > send);
        final String body = helper.substring(send, end);

        final int ready = body.indexOf("if (!is_group_text_send_ready(conn, peers))");
        assertTrue(ready > 0);
        assertTrue(body.indexOf("tox_group_send_message(group_num, 0, message)") > ready);
        // Kept for the flush at once: no reconnect of a connected group, no sleep, the tox thread woken.
        final String alone = body.substring(ready, body.indexOf("return GROUP_SEND_QUEUE_WHEN_UNCONNECTED;", ready));
        assertFalse(alone.contains("schedule_group_auto_reconnect("));
        assertFalse(alone.contains("Thread.sleep("));
        assertTrue(alone.contains("TrifaToxService.wakeup_tox_thread()"));
        assertTrue(alone.contains("nudge_public_group_dht(group_num, group_identifier)"));
    }

    /**
     * KHANDAQ (UX-1, 02.12.2026): Send waits while our own node is not online (head-and-field, "Our own node is off
     * or connecting"). toxcore counts the group connected, and its members confirmed, for a while after the network
     * goes, and took the text with a message id: it showed as sent under "No network".
     */
    @Test
    public void theSendKeepsTheMessageWhileOurOwnNodeIsNotOnline() throws Exception
    {
        final String helper = AntispamOnRequestTest.code(source("HelperGroup.java"));
        final int tries = helper.indexOf("private static long send_group_text_message_tries(");
        assertTrue(tries > 0);
        final int end = helper.indexOf("static String group_identifier_short(", tries);
        assertTrue(end > tries);
        final String body = helper.substring(tries, end);

        // First in every attempt: before the group is looked up in toxcore, asked whether it is connected, sent to.
        // KHANDAQ (UX-1, NET-01): our own node online, and once it came back, the group's peers confirmed again.
        final int own = body.indexOf("final long own_node_wait = own_node_group_wait_ms(group_identifier, group_num);");
        assertTrue(own > 0);
        assertTrue(body.indexOf("if (own_node_wait != GroupResendSettle.GOES)", own) > own);
        assertTrue(body.indexOf("ensure_group_in_tox(group_identifier)") > own);
        assertTrue(body.indexOf("tox_group_is_connected(group_num)") > own);
        assertTrue(body.indexOf("tox_group_send_message(group_num, 0, message)") > own);
        // It waits at once: no retry that sleeps, no reconnect of a group that cannot be reached either way.
        final String waits = body.substring(own, body.indexOf("return GROUP_SEND_QUEUE_WHEN_UNCONNECTED;", own));
        assertFalse(waits.contains("Thread.sleep("));
        assertFalse(waits.contains("schedule_group_auto_reconnect("));
        assertFalse(waits.contains("tox_group_"));

        // toxcore's count of the group's confirmed peers is read only while our node is online; while the peers still
        // confirm, the group's queue is looked at again (a flush), and the watchdog's flush stays.
        final int wait = helper.indexOf("static long own_node_group_wait_ms(");
        assertTrue(wait > 0);
        final String waitBody = helper.substring(wait, helper.indexOf("private static void look_at_group_queue_later(",
                                                                       wait));
        assertTrue(waitBody.contains("final boolean online = own_node_online_now();"));
        assertTrue(waitBody.contains("(online && (group_num >= 0)) ? tox_group_peer_count(group_num) : -1L;"));
        assertTrue(waitBody.contains("group_resend_settle.waitMs(key, online, peers, group_resend_clock.getAsLong());"));
        assertTrue(waitBody.contains("group_resend_look.accept(key, wait);"));
        final int later = helper.indexOf("private static void look_at_group_queue_later(");
        final String look = helper.substring(later, helper.indexOf("static long send_group_text_message_resilient(",
                                                                   later));
        // The look, when it comes, lets the next one be set, then flushes the group's queue.
        final int scheduled = look.indexOf("pending_group_flush_delay_exec.schedule(() -> {");
        assertTrue(scheduled > 0);
        final int looked = look.indexOf("group_resend_settle.looked(key);", scheduled);
        assertTrue(looked > scheduled);
        assertTrue(look.indexOf("schedule_pending_group_message_flush(key);", scheduled) > looked);

        // Our node as the Network screen and the header say it: online only directly or through a relay.
        final int online = helper.indexOf("static boolean own_node_online_now()");
        assertTrue(online > 0);
        assertTrue(helper.indexOf("return AirConversationModel.nodeOnline(AirNetworkActivity.stateNow());", online)
                   > online);
    }

    @Test
    public void aTextThatWaitedForOurNodeGoesOnceItIsBack() throws Exception
    {
        // The delivery watchdog sends the waiting texts of every group on each tick of the Tox loop, and at once when
        // toxcore connects again; a group whose connection toxcore never dropped tells nobody that it is back.
        final String watchdog = AntispamOnRequestTest.code(source("MessageDeliveryWatchdog.java"));
        final int tick = watchdog.indexOf("static void tick()");
        assertTrue(tick > 0);
        assertTrue(watchdog.indexOf("flush_all_pending_group_messages();", tick) > tick);
        assertTrue(watchdog.contains("message_id_toxEq(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX)."));
        assertTrue(watchdog.contains("HelperGroup.flush_pending_group_messages(gid);"));
        assertTrue(AntispamOnRequestTest.code(source("TrifaToxService.java")).contains("MessageDeliveryWatchdog.tick();"));
        assertTrue(AntispamOnRequestTest.code(source("DeliveryRestoreCoordinator.java"))
                           .contains("MessageDeliveryWatchdog.tick();"));

        // KHANDAQ (UX-1, NET-01): the waits of the groups' queues see our node come back: each tick, before anything
        // else, and toxcore's self connection, as it was and as it is.
        final int observe = watchdog.indexOf("HelperGroup.observe_own_node();", tick);
        assertTrue(observe > tick);
        assertTrue(observe < watchdog.indexOf("if (!is_tox_started)", tick));
        final String main = AntispamOnRequestTest.code(source("MainActivity.java"));
        final int callback = main.indexOf("static void android_tox_callback_self_connection_status_cb_method(");
        assertTrue(callback > 0);
        final int set = main.indexOf("global_self_connection_status = a_TOX_CONNECTION;", callback);
        final int before = main.indexOf("HelperGroup.observe_own_node(connection_status_prev);", callback);
        final int after = main.indexOf("HelperGroup.observe_own_node();", callback);
        assertTrue(set > callback);
        assertTrue(before > set);
        assertTrue(after > before);
        assertTrue(after < main.indexOf("DeliveryRestoreCoordinator.onConnectionRestored();", callback));
        // And Android's network going and coming back, which our node's state reads too.
        final String monitor = AntispamOnRequestTest.code(source("NetworkConnectivityMonitor.java"));
        for (final String callbackName : new String[]{"public void onAvailable(", "public void onLost("})
        {
            final int at = monitor.indexOf(callbackName);
            assertTrue(callbackName, at > 0);
            final int next = monitor.indexOf("@Override", at);
            final int observed = monitor.indexOf("HelperGroup.observe_own_node();", at);
            assertTrue(callbackName, observed > at && (next < 0 || observed < next));
        }
    }

    @Test
    public void aTextThatWaitsForOurNodeShowsAsWaiting() throws Exception
    {
        // The transit mark, not the clock of a message on its way, while the group is counted connected and our own
        // node is not online.
        final String holder = AntispamOnRequestTest.code(source("GroupMessageListHolder_text_outgoing_read.java"));
        final int takes = holder.indexOf("private static boolean groupTakesMessageNow(");
        assertTrue(takes > 0);
        final int own = holder.indexOf("return (groupNum >= 0) && HelperGroup.own_node_online_now()", takes);
        assertTrue(own > takes);
        assertTrue(holder.indexOf("&& HelperGroup.is_group_text_send_ready(", own) > own);
    }

    @Test
    public void aTextThatWaitedRedrawsItsRowWhenItGoes() throws Exception
    {
        // KHANDAQ (UX-1, 02.12.2026): by hand, the text went 14 s after the network came back and its row in the open
        // chat kept the transit mark until the chat was opened again: the flush refreshed the header, not the row.
        final String helper = AntispamOnRequestTest.code(source("HelperGroup.java"));
        final int pass = helper.indexOf("private static void flush_pending_group_messages_pass(");
        assertTrue(pass > 0);
        final int end = helper.indexOf("static boolean needs_fast_group_iterate()", pass);
        assertTrue(end > pass);
        final String body = helper.substring(pass, end);

        // KHANDAQ (task 50): each part that went comes back to pending_part_went, the first to the row that waited.
        final int went = body.indexOf("private static void pending_part_went(");
        assertTrue(went > 0);
        // Only for a part that went: a text that still waits keeps its row as it is.
        final int waits = body.indexOf("if (!HelperFriend.is_group_text_send_success(message_id))", went);
        assertTrue(waits > went);
        final int id = body.indexOf("message_id_tox(fourbytes_of_long_to_hex(message_id)).", waits);
        assertTrue(id > waits);
        final int reread = body.indexOf("orma.selectFromGroupMessage().idEq(row_id).", id);
        assertTrue("the row as stored now", reread > id);
        final int row = body.indexOf("update_group_message_in_list(sent.get(0));", reread);
        assertTrue("the open chat redraws it", row > reread);
        final int list = body.indexOf(
                "HelperFriend.refresh_chat_list_group_row_wrapper(group_identifier.toLowerCase(Locale.ENGLISH));", id);
        assertTrue("the chat list redraws it", list > id);
    }

    @Test
    public void aMemberJoiningFlushesTheWaitingMessagesInEveryGroup() throws Exception
    {
        final String main = AntispamOnRequestTest.code(source("MainActivity.java"));
        final int join = main.indexOf("static void android_tox_callback_group_peer_join_cb_method(");
        assertTrue(join > 0);
        final int end = main.indexOf("static void android_tox_callback_group_peer_exit_cb_method(", join);
        assertTrue(end > join);
        final String body = main.substring(join, end);

        // KHANDAQ (12.12.2026, rule 38): the block of a public group whose shared state this device has.
        final int publicOnly = body.indexOf("if (NgcHistoryPrivacy.servesRecent(group_number))");
        final int flush = body.indexOf("HelperGroup.schedule_pending_group_message_flush(temp_group_identifier,");
        assertTrue(publicOnly > 0);
        assertTrue(flush > publicOnly);
        // Outside the public-only block: each brace opened after its "if" is closed before the flush.
        final String between = body.substring(publicOnly, flush);
        assertEquals(count(between, '{'), count(between, '}'));
        assertTrue(body.indexOf("HelperGroup.GROUP_PEER_JOIN_FLUSH_DELAY_MS", flush) > flush);
        assertTrue(HelperGroup.GROUP_PEER_JOIN_FLUSH_DELAY_MS > 0L);
    }

    @Test
    public void historyIsNotServedForAMessageThatHasNotGoneOut() throws Exception
    {
        // Served under the PENDING placeholder, the joiner kept it, and again under the real id the flush gave it.
        final String helper = AntispamOnRequestTest.code(source("HelperGroup.java"));
        final int serve = helper.indexOf("static void sync_group_message_history(final long group_number, final long peer_id)");
        assertTrue(serve > 0);
        // KHANDAQ (29.11.2026): the serve asks NgcHistoryServePolicy of each row, which turns that one down.
        final int skip = helper.indexOf("if (!NgcHistoryServePolicy.isServable(gm))", serve);
        assertTrue(skip > serve);
        final com.zoffcc.applications.sorm.GroupMessage waiting = new com.zoffcc.applications.sorm.GroupMessage();
        waiting.direction = 1;
        waiting.tox_group_peer_pubkey = "A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1";
        waiting.message_id_tox = HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX;
        assertFalse(NgcHistoryServePolicy.isServable(waiting));
        assertTrue(helper.indexOf("NgcSignedHistory.sendSignedTextTo(group_identifier, peer_pubkey, gm)", serve) > skip);
        assertTrue(helper.indexOf("send_ngch_syncmsg(group_identifier, peer_pubkey, gm)", serve) > skip);
    }

    @Test
    public void aWaitingMessageShowsAsWaitingWhileNobodyElseIsInTheGroup() throws Exception
    {
        // The transit mark, not the clock of a message on its way, while the group is connected with only us.
        final String holder = AntispamOnRequestTest.code(source("GroupMessageListHolder_text_outgoing_read.java"));
        assertTrue(holder.contains("HelperGroup.is_group_text_send_ready(MainActivity.tox_group_is_connected(groupNum),"));
    }

    private static int count(final String text, final char c)
    {
        int n = 0;
        for (int i = 0; i < text.length(); i++)
        {
            if (text.charAt(i) == c)
            {
                n++;
            }
        }
        return n;
    }

    private static String source(final String name) throws java.io.IOException
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"src/main/java", "app/src/main/java"})
        {
            final java.io.File file = new java.io.File(root, "com/zoffcc/applications/trifa/" + name);
            if (file.isFile())
            {
                return new String(java.nio.file.Files.readAllBytes(file.toPath()), java.nio.charset.StandardCharsets.UTF_8);
            }
        }
        throw new AssertionError(name + " not found from " + new java.io.File("").getAbsolutePath());
    }
}
