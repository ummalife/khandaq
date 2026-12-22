package com.zoffcc.applications.trifa;

import com.zoffcc.applications.trifa.AirModel.NetworkState;

import org.junit.Test;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (PRS-03, the owner's task 36, docs/DESIGN-online-badge.md section 4): as our own node comes online the chat
 * list keeps showing it as it was until the reports of the contacts settle, 1.5 s without one and 6 s after it came
 * online at the most, so that the dots of that moment come together; our node going off shows at once. The numbers of
 * iOS's AirListModelTests (testTheDotsOfTheFirstSecondsOnlineComeTogether), in milliseconds.
 */
public class AirPresenceSettlingTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void the_dots_of_the_first_seconds_online_come_together()
    {
        final AirPresenceSettling settling = new AirPresenceSettling(NetworkState.CONNECTING, 100_000L);
        assertTrue(settling.holds(100_000L));
        assertTrue(settling.holds(101_400L));
        assertFalse(settling.holds(101_500L));
        assertEquals(NetworkState.CONNECTING, settling.ownNode(NetworkState.DIRECT, 101_000L));
        assertEquals(NetworkState.CONNECTING, settling.ownNode(NetworkState.RELAY, 101_000L));
        assertEquals("our node went off: the list says so at once", NetworkState.OFFLINE,
                     settling.ownNode(NetworkState.OFFLINE, 101_000L));
        assertEquals(NetworkState.DIRECT, settling.ownNode(NetworkState.DIRECT, 101_500L));

        // A report every second keeps it, never past 6 s after our node came online.
        for (long second = 101_000L; second <= 110_000L; second += 1_000L)
        {
            settling.presenceChanged(second);
        }
        assertEquals(106_000L, settling.ends());
        assertTrue(settling.holds(105_900L));
        assertFalse(settling.holds(106_000L));
        assertEquals(NetworkState.DIRECT, settling.ownNode(NetworkState.DIRECT, 106_000L));

        // A report late in the quiet time moves its end, one early does not shorten it.
        final AirPresenceSettling quiet = new AirPresenceSettling(NetworkState.OFFLINE, 0L);
        quiet.presenceChanged(1_000L);
        assertEquals(2_500L, quiet.ends());
        quiet.presenceChanged(500L);
        assertEquals(2_500L, quiet.ends());
        assertEquals(NetworkState.OFFLINE, quiet.shown);
        assertEquals(0L, quiet.began);
    }

    /**
     * From one build of the list to the next (AirRepository): a hold begins only where the list on the screen showed
     * our node not online and the build finds it online; reports keep it; it ends by itself, with our node going off,
     * and with the screen coming back.
     */
    @Test
    public void a_hold_begins_where_the_list_on_screen_showed_our_node_not_online()
    {
        final AirPresenceSettling.Tracker tracker = new AirPresenceSettling.Tracker();
        // The first build since the screen came shows our node as it is, online or not: nothing on the screen to keep.
        assertEquals(NetworkState.DIRECT, tracker.ownNode(NetworkState.DIRECT, false, 0L));
        assertEquals(-1L, tracker.ends());
        // Online already: nothing to wait for.
        assertEquals(NetworkState.RELAY, tracker.ownNode(NetworkState.RELAY, true, 1_000L));
        assertEquals(-1L, tracker.ends());

        // Our node goes off: at once.
        assertEquals(NetworkState.OFFLINE, tracker.ownNode(NetworkState.OFFLINE, true, 2_000L));
        assertEquals(NetworkState.CONNECTING, tracker.ownNode(NetworkState.CONNECTING, true, 3_000L));
        // And comes online: the list keeps showing it connecting while the contacts report.
        assertEquals(NetworkState.CONNECTING, tracker.ownNode(NetworkState.DIRECT, true, 10_000L));
        assertEquals(11_500L, tracker.ends());
        tracker.presenceChanged(11_000L);
        assertEquals(12_500L, tracker.ends());
        assertEquals(NetworkState.CONNECTING, tracker.ownNode(NetworkState.DIRECT, true, 12_000L));
        // A build after the quiet time shows our node as it is, and the hold is over.
        assertEquals(NetworkState.DIRECT, tracker.ownNode(NetworkState.DIRECT, true, 12_500L));
        assertEquals(-1L, tracker.ends());
        tracker.presenceChanged(13_000L);
        assertEquals("a report with no hold keeps nothing", -1L, tracker.ends());
        assertEquals(NetworkState.DIRECT, tracker.ownNode(NetworkState.DIRECT, true, 13_000L));

        // Never longer than 6 s, however often the contacts report.
        tracker.ownNode(NetworkState.OFFLINE, true, 20_000L);
        assertEquals(NetworkState.OFFLINE, tracker.ownNode(NetworkState.DIRECT, true, 21_000L));
        for (long now = 21_000L; now < 30_000L; now += 500L)
        {
            tracker.presenceChanged(now);
        }
        assertEquals(27_000L, tracker.ends());
        assertEquals(NetworkState.OFFLINE, tracker.ownNode(NetworkState.RELAY, true, 26_999L));
        assertEquals(NetworkState.RELAY, tracker.ownNode(NetworkState.RELAY, true, 27_000L));

        // Our node going off ends a hold at once.
        tracker.ownNode(NetworkState.CONNECTING, true, 40_000L);
        assertEquals(NetworkState.CONNECTING, tracker.ownNode(NetworkState.DIRECT, true, 41_000L));
        assertEquals(NetworkState.OFFLINE, tracker.ownNode(NetworkState.OFFLINE, true, 41_500L));
        assertEquals(-1L, tracker.ends());

        // A list that was not on the screen keeps nothing.
        assertEquals(NetworkState.DIRECT, tracker.ownNode(NetworkState.DIRECT, false, 42_000L));
        assertEquals(-1L, tracker.ends());

        // The screen coming back forgets the hold and what was heard: its first build shows our node as it is.
        tracker.ownNode(NetworkState.CONNECTING, true, 50_000L);
        assertEquals(NetworkState.CONNECTING, tracker.ownNode(NetworkState.DIRECT, true, 51_000L));
        tracker.forget();
        assertEquals(-1L, tracker.ends());
        assertEquals(NetworkState.DIRECT, tracker.ownNode(NetworkState.DIRECT, true, 51_100L));
        assertEquals(-1L, tracker.ends());
    }

    /**
     * The hold in AirRepository: the screen coming forgets it before its first build; a build holds our node only over
     * a list that was loaded, and the list builds again at the hold's end, later if a report moved it; a contact's
     * link or word (OnlineAsks) is a report the hold waits for.
     */
    @Test
    public void the_list_builds_again_at_the_end_of_the_hold_and_a_screen_that_comes_forgets_it()
    {
        final String repository = read(JAVA + "AirRepository.java");
        assertInOrder(bare(body(repository, "static void start(final Context context, final Listener next)")),
                      "worker().post(AirRepository::forgetOwnNodeOnWorker);", "requestRefreshNow();");
        assertEquals("{worker().removeCallbacks(SETTLED);OWN_NODE_SHOWN.forget();}",
                     bare(body(repository, "private static void forgetOwnNodeOnWorker()")));
        assertTrue(bare(repository).contains("finalAirModel.NetworkStatenetwork=OWN_NODE_SHOWN.ownNode("
                                             + "AirModel.NetworkState.from(TRIFAGlobals.global_self_connection_status,"
                                             + "TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY,"
                                             + "NetworkConnectivityMonitor.defaultNetworkLost(),"
                                             + "RestrictedNetworkMode.MODE.restricted()),latest.loaded,"
                                             + "SystemClock.elapsedRealtime());settleLaterOnWorker();"));
        assertEquals("{finallongends=OWN_NODE_SHOWN.ends();if(ends<0L){return;}worker().removeCallbacks(SETTLED);"
                     + "worker().postDelayed(SETTLED,Math.max(0L,ends-SystemClock.elapsedRealtime()));}",
                     bare(body(repository, "private static void settleLaterOnWorker()")));
        assertEquals("{finallongends=OWN_NODE_SHOWN.ends();if(ends<0L){return;}"
                     + "finallongleft=ends-SystemClock.elapsedRealtime();if(left>0L){"
                     + "worker().postDelayed(SETTLED,left);return;}dirty=true;reschedule(0L);}",
                     bare(body(repository, "private static void settledOnWorker()")));
        assertInOrder(bare(body(read(JAVA + "OnlineAsks.java"), "void contact(final String contactKey)")),
                      "AirRepository.presenceReported();", "AirMemberPresence.contactChanged(contactKey);");
    }

    /**
     * The logs of the first seconds after a start (trifa.AirPresence, trifa.OnlineAsks) are a debug build's, and say
     * counts, our own node's state and what a contact asks: no name, key or text.
     */
    @Test
    public void the_logs_of_presence_are_a_debug_builds_and_say_no_name_key_or_text()
    {
        final String log = bare(body(read(JAVA + "AirRepository.java"),
                                     "private static void logPresence(final AirModel.NetworkState shown,"));
        assertTrue(log.startsWith("{if(!BuildConfig.DEBUG){return;}"));
        assertTrue(log.contains("finalStringnow=\"list:own=\"+shown+(OWN_NODE_SHOWN.ends()>=0L?\":held\":\"\")"
                                + "+\":dots=\"+dots+\":approximate=\"+approximate;"));
        assertTrue(log.endsWith("if(!now.equals(presenceLogged)){presenceLogged=now;"
                                + "HelperGeneric.logI(PRESENCE_TAG,now);}}"));
        final String said = bare(body(read(JAVA + "OnlineAsks.java"), "static void contactSaid("));
        assertTrue(said.contains("HelperGeneric.logI(TAG,\"contactSaid:asks=\"+asks+(changed?\":keptnow\":"
                                 + "\":askept\"));"));
        assertFalse(said.contains("Log.i("));
    }
}
