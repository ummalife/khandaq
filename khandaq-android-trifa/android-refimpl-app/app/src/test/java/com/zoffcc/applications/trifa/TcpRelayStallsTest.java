package com.zoffcc.applications.trifa;

import com.google.common.io.BaseEncoding;

import org.junit.Test;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.BootstrapPlanner.Ip.V4;
import static com.zoffcc.applications.trifa.NetworkDiagnosticsReportTest.bare;
import static com.zoffcc.applications.trifa.NetworkDiagnosticsReportTest.body;
import static com.zoffcc.applications.trifa.NetworkDiagnosticsReportTest.source;
import static com.zoffcc.applications.trifa.ToxThreadTasksTest.callsIn;
import static com.zoffcc.applications.trifa.ToxThreadTasksTest.count;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (wave 2, C2, docs/NETWORK.md rules 15 to 20): the relays that stall. Offline, every pass first has toxcore
 * drop the relays that keep stalling, and only then reads the report; the relays of the list it dropped rest 5 minutes.
 * Each start over has toxcore forget every stall. Both calls run on the tox thread, and a native library from before
 * C2 turns C2 off instead of throwing UnsatisfiedLinkError into the passes.
 */
public class TcpRelayStallsTest
{
    private static final long WAIT_S = 10;
    private static final List<BootstrapPlanner.Row> NONE = Collections.emptyList();
    private static final String FIRST = key(0x1A2B3C4D);
    private static final String SECOND = key(0x5E6F7A8B);
    private static final String THIRD = key(0x90ABCDEF);
    /** A relay toxcore took from a friend: in no list. */
    private static final String FRIENDS = key(0x0F1E2D3C);

    /** toxcore's calls of C2 as a test has them answer: each call by its name, its thread, and the buffer it had. */
    private static final class Toxcore implements TcpRelayStalls.Natives
    {
        final List<String> calls = Collections.synchronizedList(new ArrayList<String>());
        final List<Thread> threads = Collections.synchronizedList(new ArrayList<Thread>());
        final List<ByteBuffer> buffers = Collections.synchronizedList(new ArrayList<ByteBuffer>());
        /** The keys the next drops drop, in toxcore's order: as many as the buffer has room for are written. */
        volatile List<String> drops = Collections.emptyList();
        /** What the next drops return; null for how many they drop. */
        volatile Long says;
        /** What the next calls throw, if anything. */
        volatile RuntimeException fails;
        /** Runs within each drop, as another thread could at that moment. */
        volatile Runnable meanwhile = () -> {
        };

        @Override
        public long drop(final ByteBuffer droppedKeys)
        {
            calls.add("drop");
            threads.add(Thread.currentThread());
            buffers.add(droppedKeys);
            if (fails != null)
            {
                throw fails;
            }
            final List<String> keys = drops;
            final int room = droppedKeys.capacity() / TcpRelayStalls.KEY_BYTES;
            for (int i = 0; i < Math.min(keys.size(), room); i++)
            {
                final byte[] key = BaseEncoding.base16().decode(keys.get(i));
                for (int b = 0; b < key.length; b++)
                {
                    droppedKeys.put(i * TcpRelayStalls.KEY_BYTES + b, key[b]);
                }
            }
            // toxcore writes through the address, from the start, whatever the position: the position says nothing.
            droppedKeys.position(TcpRelayStalls.KEY_BYTES);
            meanwhile.run();
            final Long n = says;
            return n == null ? keys.size() : n;
        }

        @Override
        public void forget()
        {
            calls.add("forget");
            threads.add(Thread.currentThread());
            if (fails != null)
            {
                throw fails;
            }
        }
    }

    /**
     * A native library from before C2: no library holds these two, so the JVM, as ART does, throws UnsatisfiedLinkError
     * at their first call.
     */
    private static final class Unlinked implements TcpRelayStalls.Natives
    {
        final AtomicInteger calls = new AtomicInteger();

        private static native long tox_khandaq_drop_stalled_tcp_relays(ByteBuffer droppedKeys);

        private static native void tox_khandaq_forget_tcp_relay_stalls();

        @Override
        public long drop(final ByteBuffer droppedKeys)
        {
            calls.incrementAndGet();
            return tox_khandaq_drop_stalled_tcp_relays(droppedKeys);
        }

        @Override
        public void forget()
        {
            calls.incrementAndGet();
            tox_khandaq_forget_tcp_relay_stalls();
        }
    }

    // =============================================================================================
    // the drop (rules 16 and 17)
    // =============================================================================================

    @Test
    public void offline_each_pass_has_toxcore_drop_and_online_none_does()
    {
        // KHANDAQ (wave 2, C2, docs/NETWORK.md rule 16): online friends ride on those relays, so no pass asks.
        final Toxcore toxcore = new Toxcore();
        final TcpRelayStalls stalls = stalls(new BootstrapPlanner(), toxcore, new ArrayList<String>());
        final List<BootstrapPlanner.Node> nodes = list();
        assertSame(TcpRelayStalls.Dropped.NOT_ASKED, stalls.drop(true, nodes, 0L));
        assertTrue(toxcore.calls.isEmpty());
        final TcpRelayStalls.Dropped none = stalls.drop(false, nodes, 1_000L);
        assertEquals(0, none.count);
        assertTrue(none.keys.isEmpty());
        assertEquals(Collections.singletonList("drop"), toxcore.calls);
        assertSame(TcpRelayStalls.Dropped.NOT_ASKED, stalls.drop(true, nodes, 2_000L));
        assertEquals(Collections.singletonList("drop"), toxcore.calls);
        // Each offline pass asks again.
        stalls.drop(false, nodes, 3_000L);
        assertEquals(Arrays.asList("drop", "drop"), toxcore.calls);
        // Without a Tox toxcore says -1, and nothing was asked of it.
        toxcore.says = -1L;
        assertSame(TcpRelayStalls.Dropped.NOT_ASKED, stalls.drop(false, nodes, 4_000L));
        assertEquals(-1, TcpRelayStalls.Dropped.NOT_ASKED.count);
        assertTrue(TcpRelayStalls.Dropped.NOT_ASKED.keys.isEmpty());
    }

    @Test
    public void the_relays_of_the_list_it_dropped_rest_and_each_one_it_names_is_said_by_eight_digits()
    {
        // KHANDAQ (wave 2, C2, docs/NETWORK.md rule 17): the passes never add the relays toxcore took from friends, so
        // those do not rest; the log and "Copy diagnostics" still say each by the first 8 digits of its key.
        final BootstrapPlanner planner = new BootstrapPlanner();
        final Toxcore toxcore = new Toxcore();
        final List<String> log = new ArrayList<>();
        final TcpRelayStalls stalls = stalls(planner, toxcore, log);
        final List<BootstrapPlanner.Node> nodes = list();
        assertEquals(3, planner.plan(nodes, null, 0L, false, true, false).relays.size());

        toxcore.drops = Arrays.asList(FIRST, FRIENDS, THIRD);
        final TcpRelayStalls.Dropped dropped = stalls.drop(false, nodes, 1_000L);
        assertEquals(3, dropped.count);
        assertEquals(Arrays.asList("1A2B3C4D", "0F1E2D3C", "90ABCDEF"), dropped.keys);
        // Online from then on, so that no rule 11 pick takes a resting relay: the first and the third rest, the second
        // is still in its handshake.
        final BootstrapPlanner.Pass next = planner.plan(nodes, null, 1_000L, false, true, true);
        assertEquals(2, next.resting);
        assertEquals(1, next.settling);
        assertTrue(next.relays.isEmpty());
        // The second, whose handshake ran out meanwhile, is added again; the two that rest are not, until their rest
        // is over.
        final BootstrapPlanner.Pass resting = planner.plan(nodes, null, 1_000L + BootstrapPlanner.REST_MS - 1L, false,
                                                           true, true);
        assertEquals(2, resting.resting);
        assertEquals(Collections.singletonList("198.51.100.2:443"), addresses(resting.relays));
        final BootstrapPlanner.Pass rested = planner.plan(nodes, null, 1_000L + BootstrapPlanner.REST_MS, false, true,
                                                          true);
        assertEquals(0, rested.resting);
        assertEquals(Arrays.asList("198.51.100.1:443", "198.51.100.3:443"), addresses(rested.relays));
        assertTrue(log.toString(), log.isEmpty());
    }

    @Test
    public void a_relay_of_the_persons_own_nodes_is_said_as_custom_and_never_by_its_key()
    {
        // KHANDAQ (task 45, docs/NETWORK.md rule 59): a node of the tier custom in the pass, or a key of the person's
        // list a pass could not take (a name not found yet): no digit of its key goes into the log.
        final BootstrapPlanner planner = new BootstrapPlanner();
        final Toxcore toxcore = new Toxcore();
        final List<String> log = new ArrayList<>();
        final TcpRelayStalls stalls = stalls(planner, toxcore, log);
        final List<BootstrapPlanner.Node> nodes = BootstrapPlanner.nodes(
                null, null, NONE, NONE, NONE,
                Collections.singletonList(new BootstrapPlanner.Row("192.0.2.7", 443, FIRST)), V4);
        assertEquals(BootstrapPlanner.TIER_CUSTOM, nodes.get(0).tier);
        toxcore.drops = Arrays.asList(FIRST, SECOND, FRIENDS);
        final TcpRelayStalls.Dropped dropped = stalls.drop(false, nodes,
                                                           Collections.singleton(SECOND.toLowerCase(Locale.ROOT)),
                                                           1_000L);
        assertEquals(Arrays.asList("custom", "custom", "0F1E2D3C"), dropped.keys);
        // Without the list's keys, a node of the tier custom still goes unnamed.
        toxcore.drops = Collections.singletonList(FIRST);
        assertEquals(Collections.singletonList("custom"), stalls.drop(false, nodes, 2_000L).keys);
        assertTrue(log.toString(), log.isEmpty());
    }

    @Test
    public void toxcore_writes_the_keys_from_the_start_of_a_direct_buffer_with_room_for_every_relay_it_holds()
    {
        // KHANDAQ (wave 2, C2): toxcore writes the keys of the first capacity / 32 relays it drops from the start of
        // the buffer, through its address, and counts those beyond. A relay toxcore holds came from a pass, from a
        // friend or from the save: the room is that of the list and 64 more, then of the most that one drop counted.
        final Toxcore toxcore = new Toxcore();
        final List<String> log = new ArrayList<>();
        final TcpRelayStalls stalls = stalls(new BootstrapPlanner(), toxcore, log);
        final List<BootstrapPlanner.Node> nodes = list();

        toxcore.drops = Arrays.asList(SECOND, FRIENDS);
        assertEquals(Arrays.asList("5E6F7A8B", "0F1E2D3C"), stalls.drop(false, nodes, 0L).keys);
        final ByteBuffer first = toxcore.buffers.get(0);
        assertTrue(first.isDirect());
        assertEquals(0, first.capacity() % TcpRelayStalls.KEY_BYTES);
        assertTrue(first.capacity() / TcpRelayStalls.KEY_BYTES >= nodes.size() + TcpRelayStalls.ROOM_BEYOND_THE_LIST);
        // The next drop writes over the last one from the start again: only the keys it counts are read.
        toxcore.drops = Collections.singletonList(THIRD);
        assertEquals(Collections.singletonList("90ABCDEF"), stalls.drop(false, nodes, 1_000L).keys);

        // A drop that counted more than the buffer held: it named as many as fit, and the next one has room for all.
        final int room = first.capacity() / TcpRelayStalls.KEY_BYTES;
        final int many = room + 133;
        toxcore.drops = keys(many);
        final TcpRelayStalls.Dropped beyond = stalls.drop(false, nodes, 2_000L);
        assertEquals(many, beyond.count);
        assertEquals(room, beyond.keys.size());
        assertEquals(keys(many).get(room - 1).substring(0, TcpRelayStalls.KEY_DIGITS_SAID),
                     beyond.keys.get(room - 1));
        final TcpRelayStalls.Dropped all = stalls.drop(false, nodes, 3_000L);
        assertTrue(toxcore.buffers.get(3).isDirect());
        assertTrue(toxcore.buffers.get(3).capacity() / TcpRelayStalls.KEY_BYTES >= many);
        assertEquals(many, all.keys.size());
        // A count past any number of relays toxcore could hold grows the room no further than MAX_ROOM.
        toxcore.says = Long.MAX_VALUE;
        assertEquals(Integer.MAX_VALUE, stalls.drop(false, nodes, 4_000L).count);
        toxcore.says = null;
        toxcore.drops = Collections.emptyList();
        assertEquals(0, stalls.drop(false, nodes, 5_000L).count);
        assertEquals(TcpRelayStalls.MAX_ROOM * TcpRelayStalls.KEY_BYTES, toxcore.buffers.get(5).capacity());
        assertTrue(log.toString(), log.isEmpty());
    }

    // =============================================================================================
    // the load check
    // =============================================================================================

    @Test
    public void a_library_without_the_calls_of_c2_turns_c2_off_and_the_passes_go_on()
    {
        // KHANDAQ (wave 2, C2): a libjni-c-toxcore.so from before C2 lacks both symbols, and the first call of either
        // finds that out. No UnsatisfiedLinkError leaves it, and neither call is made again.
        final BootstrapPlanner planner = new BootstrapPlanner();
        final Unlinked unlinked = new Unlinked();
        final List<String> log = new ArrayList<>();
        final TcpRelayStalls stalls = stalls(planner, unlinked, log);
        final List<BootstrapPlanner.Node> nodes = list();
        planner.plan(nodes, null, 0L, false, true, false);
        assertSame(TcpRelayStalls.Dropped.NOT_ASKED, stalls.drop(false, nodes, 1_000L));
        assertEquals(1, unlinked.calls.get());
        assertEquals(1, log.size());
        assertTrue(log.get(0), log.get(0).startsWith("off: "));
        assertSame(TcpRelayStalls.Dropped.NOT_ASKED, stalls.drop(false, nodes, 2_000L));
        stalls.forgetSoon();
        assertEquals(1, unlinked.calls.get());
        assertEquals(1, log.size());
        // The passes go on as they did before C2.
        assertEquals(0, planner.plan(nodes, null, 2_000L, false, true, true).resting);

        // The forget of a start over may be the first call.
        final Unlinked first = new Unlinked();
        final TcpRelayStalls forgetFirst = stalls(new BootstrapPlanner(), first, log);
        forgetFirst.forgetSoon();
        assertEquals(1, first.calls.get());
        assertEquals(2, log.size());
        assertTrue(log.get(1), log.get(1).startsWith("off: "));
        assertSame(TcpRelayStalls.Dropped.NOT_ASKED, forgetFirst.drop(false, nodes, 0L));
        assertEquals(1, first.calls.get());
    }

    @Test
    public void a_call_that_fails_otherwise_is_logged_and_leaves_c2_on()
    {
        final Toxcore toxcore = new Toxcore();
        final List<String> log = new ArrayList<>();
        final TcpRelayStalls stalls = stalls(new BootstrapPlanner(), toxcore, log);
        final List<BootstrapPlanner.Node> nodes = list();
        toxcore.fails = new IllegalStateException("no tox");
        assertSame(TcpRelayStalls.Dropped.NOT_ASKED, stalls.drop(false, nodes, 0L));
        stalls.forgetSoon();
        assertEquals(Arrays.asList("drop failed: java.lang.IllegalStateException: no tox",
                                   "forget failed: java.lang.IllegalStateException: no tox"), log);
        toxcore.fails = null;
        toxcore.drops = Collections.singletonList(FIRST);
        assertEquals(1, stalls.drop(false, nodes, 1_000L).count);
        stalls.forgetSoon();
        assertEquals(Arrays.asList("drop", "forget", "drop", "forget"), toxcore.calls);
    }

    // =============================================================================================
    // the forget (rules 19 and 20)
    // =============================================================================================

    @Test
    public void a_start_over_has_toxcore_forget_on_the_tox_thread_and_before_the_next_drop() throws Exception
    {
        // KHANDAQ (wave 2, C2, docs/NETWORK.md rules 19 and 20): the passes start over on the main thread (another
        // network, "Reconnect", the app in front, a push wake), and the forget waits for the tox thread. A pass the tox
        // thread makes before it drains has the forget made first: the stalls of the old network drop nothing.
        final ExecutorService toxThread = Executors.newSingleThreadExecutor(r -> new Thread(r, "tox_iterate()"));
        try
        {
            final AtomicInteger wakes = new AtomicInteger();
            final List<String> failures = Collections.synchronizedList(new ArrayList<String>());
            final ToxThreadTasks tasks = new ToxThreadTasks(() -> false, r -> fail("no UI thread here"),
                                                            wakes::incrementAndGet,
                                                            (what, t) -> failures.add(what + ":" + t));
            final Toxcore toxcore = new Toxcore();
            final AtomicReference<TcpRelayStalls> stalls = new AtomicReference<>();
            final BootstrapPlanner planner = new BootstrapPlanner(() -> stalls.get().forgetSoon());
            stalls.set(new TcpRelayStalls(planner, toxcore, tasks, line -> failures.add("log:" + line)));
            final List<BootstrapPlanner.Node> nodes = list();
            final Thread tox = on(toxThread, () -> {
                tasks.open();
                return Thread.currentThread();
            });

            planner.startOver(0L, true);
            assertTrue(toxcore.calls.isEmpty());
            assertEquals(1, wakes.get());
            on(toxThread, () -> stalls.get().drop(false, nodes, 1_000L));
            assertEquals(Arrays.asList("forget", "drop"), toxcore.calls);
            // The forget it queued finds it made.
            assertEquals(1, (int) on(toxThread, tasks::drain));
            assertEquals(Arrays.asList("forget", "drop"), toxcore.calls);
            // A wake within 5 minutes of that start over starts nothing over, and toxcore forgets nothing.
            assertFalse(planner.wake(BootstrapPlanner.WAKE_START_OVER_MS - 1L));
            assertEquals(0, (int) on(toxThread, tasks::drain));
            // "Reconnect": the forget is made at the next drain.
            planner.startOver(2_000L, false);
            assertEquals(Arrays.asList("forget", "drop"), toxcore.calls);
            assertEquals(1, (int) on(toxThread, tasks::drain));
            assertEquals(Arrays.asList("forget", "drop", "forget"), toxcore.calls);
            // A wake once those 5 minutes are over starts over: one more forget.
            assertTrue(planner.wake(2_000L + BootstrapPlanner.WAKE_START_OVER_MS));
            assertEquals(1, (int) on(toxThread, tasks::drain));
            assertEquals(Arrays.asList("forget", "drop", "forget", "forget"), toxcore.calls);
            for (final Thread t : toxcore.threads)
            {
                assertSame(tox, t);
            }
            on(toxThread, tasks::close);
            assertTrue(failures.toString(), failures.isEmpty());
        }
        finally
        {
            toxThread.shutdownNow();
        }
    }

    @Test
    public void the_relays_of_a_drop_that_a_start_over_overtakes_do_not_rest() throws Exception
    {
        // KHANDAQ (wave 2, C2, docs/NETWORK.md rules 13 and 19): the main thread starts over while toxcore drops relays
        // on the tox thread. That start over lifts every rest, theirs too: they are tried again with the others.
        final Toxcore toxcore = new Toxcore();
        final List<String> log = new ArrayList<>();
        final AtomicReference<TcpRelayStalls> stalls = new AtomicReference<>();
        final BootstrapPlanner planner = new BootstrapPlanner(() -> stalls.get().forgetSoon());
        stalls.set(stalls(planner, toxcore, log));
        final List<BootstrapPlanner.Node> nodes = list();
        planner.plan(nodes, null, 0L, false, true, false);
        toxcore.drops = Arrays.asList(FIRST, SECOND);
        toxcore.meanwhile = () -> {
            final Thread main = new Thread(() -> planner.startOver(500L, true), "main");
            main.start();
            try
            {
                main.join(TimeUnit.SECONDS.toMillis(WAIT_S));
            }
            catch (InterruptedException e)
            {
                throw new AssertionError(e);
            }
        };
        final TcpRelayStalls.Dropped dropped = stalls.get().drop(false, nodes, 400L);
        assertEquals(2, dropped.count);
        assertEquals(Arrays.asList("drop", "forget"), toxcore.calls);
        final BootstrapPlanner.Pass next = planner.plan(nodes, null, BootstrapPlanner.SETTLE_MS, false, true, true);
        assertEquals(0, next.resting);
        assertEquals(Arrays.asList("198.51.100.1:443", "198.51.100.2:443", "198.51.100.3:443"), addresses(next.relays));
        assertTrue(log.toString(), log.isEmpty());
    }

    // =============================================================================================
    // the service
    // =============================================================================================

    @Test
    public void the_service_drops_first_on_every_offline_pass_and_forgets_on_every_start_over() throws IOException
    {
        final String service = bare(AntispamOnRequestTest.code(source("TrifaToxService.java")));
        final String pass = body(service, "privatestaticvoidbootstrap_pass(finalbooleanfast_only_asked)");
        // Rule 16: by the node's own status, before the report is read, whatever the pace: the one return before it
        // is that of a pace that waits, which makes no pass.
        assertTrue(pass, pass.contains("last_bootstrap_nodes=nodes;"
                                       + "finalbooleanonline=global_self_connection_status!=TOX_CONNECTION_NONE.value;"
                                       + "finalTcpRelayStalls.Droppeddropped=tcp_relay_stalls.drop(online,nodes,"
                                       + "own_node_keys(),started_ms);Stringreport=null;"
                                       + "try{report=MainActivity.tox_get_all_tcp_relays();}"));
        final String before = pass.substring(0, pass.indexOf("tcp_relay_stalls.drop("));
        // And the hold of the network (NET-02), first: no pass at all.
        assertTrue(before, before.startsWith("{if(NetworkHold.held()){return;}"));
        assertEquals(2, count(before, "return"));
        assertTrue(before, before.contains("if(pace==RestrictedNetworkMode.Pace.WAIT){NetworkDiagnosticsLog.log("
                                           + "\"bootstrap_pass\",\"restricted:waitsfortheslowpace\");return;}"));
        assertEquals(1, count(service, "tcp_relay_stalls.drop("));
        // What it dropped goes to the log and to "Copy diagnostics", by the same words.
        assertTrue(pass, pass.contains("pass.resting,dropped.count,dropped.keys);"));
        assertTrue(pass, pass.contains("+\"ms=\"+took_ms+NetworkDiagnosticsReport.droppedOf(record));"
                                       + "NetworkDiagnosticsReport.recordPass(record);}"));

        // Rule 19: every start over of the planner has toxcore forget, through the tox thread's queue (rule 20).
        assertTrue(service.contains("staticfinalBootstrapPlannerbootstrap_planner=newBootstrapPlanner("
                                    + "TrifaToxService::forget_tcp_relay_stalls);"));
        assertEquals("{tcp_relay_stalls.forgetSoon();}", body(service, "privatestaticvoidforget_tcp_relay_stalls()"));
        assertTrue(service.contains("staticfinalTcpRelayStallstcp_relay_stalls=newTcpRelayStalls(bootstrap_planner,"
                                    + "newTcpRelayStalls.Natives(){@Overridepubliclongdrop(finalByteBufferdroppedKeys)"
                                    + "{returnMainActivity.tox_khandaq_drop_stalled_tcp_relays(droppedKeys);}"
                                    + "@Overridepublicvoidforget(){MainActivity.tox_khandaq_forget_tcp_relay_stalls();}"
                                    + "},tox_thread_tasks,"));
        // The natives are called there only, behind the load check of TcpRelayStalls.
        final Pattern natives = Pattern.compile(
                "\\btox_khandaq_(?:drop_stalled_tcp_relays|forget_tcp_relay_stalls)\\s*\\(");
        assertEquals(Collections.singletonMap("TrifaToxService.java", 2), callsIn(natives, "MainActivity.java"));
    }

    // =============================================================================================

    private static TcpRelayStalls stalls(final BootstrapPlanner planner, final TcpRelayStalls.Natives natives,
                                         final List<String> log)
    {
        // No tox thread owns the queue: the forget runs at once on its caller's thread.
        final ToxThreadTasks ownerless = new ToxThreadTasks(() -> false, r -> fail("no UI thread here"), () -> {
        }, (what, t) -> fail(what + ": " + t));
        return new TcpRelayStalls(planner, natives, ownerless, log::add);
    }

    /** Three relays of the list, of an ASN each: FIRST on 198.51.100.1:443, SECOND on .2, THIRD on .3. */
    private static List<BootstrapPlanner.Node> list()
    {
        final String[][] info = {{FIRST, BootstrapPlanner.TIER_OTHER, "100"},
                                 {SECOND, BootstrapPlanner.TIER_OTHER, "101"},
                                 {THIRD, BootstrapPlanner.TIER_OTHER, "102"}};
        final List<BootstrapPlanner.Row> tcp = Arrays.asList(new BootstrapPlanner.Row("198.51.100.1", 443, FIRST),
                                                             new BootstrapPlanner.Row("198.51.100.2", 443, SECOND),
                                                             new BootstrapPlanner.Row("198.51.100.3", 443, THIRD));
        return BootstrapPlanner.nodes(info, null, NONE, tcp, NONE, NONE, V4);
    }

    private static List<String> addresses(final List<BootstrapPlanner.Endpoint> endpoints)
    {
        final List<String> out = new ArrayList<>();
        for (final BootstrapPlanner.Endpoint e : endpoints)
        {
            out.add(e.toString());
        }
        return out;
    }

    /** A key as toxcore and the list write it, 64 upper-case hex digits, whose first 8 are {@code head}. */
    private static String key(final int head)
    {
        return String.format("%08X%056X", head, 0xABL);
    }

    /** That many distinct keys. */
    private static List<String> keys(final int n)
    {
        final List<String> out = new ArrayList<>();
        for (int i = 0; i < n; i++)
        {
            out.add(key(0x70000000 + i));
        }
        return out;
    }

    /** Runs {@code work} on that thread and gives back what it returned. */
    private static <T> T on(final ExecutorService thread, final Callable<T> work) throws Exception
    {
        return thread.submit(work).get(WAIT_S, TimeUnit.SECONDS);
    }
}
