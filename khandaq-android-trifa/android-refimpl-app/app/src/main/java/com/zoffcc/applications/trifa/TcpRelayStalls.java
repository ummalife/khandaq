package com.zoffcc.applications.trifa;

import com.google.common.io.BaseEncoding;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * KHANDAQ (wave 2, C2, docs/NETWORK.md rules 15 to 20): toxcore's two calls on the TCP relays that stall, as the passes
 * make them. A relay stalls when toxcore had it connected and lost it, a pong missed or the socket failed; toxcore
 * counts the stalls of each relay across its own reconnects to the same address (rule 15).
 * <ul>
 * <li>{@link #drop}: while the node's own connection is none, every pass, the slow ones of the restricted-network mode
 * too, first has toxcore drop each relay that stalled 2 times within 600 s and through which no friend is online, and
 * only then reads the relays report and is planned (rule 16). The relays of the pass's list that toxcore dropped rest 5
 * minutes and are not waited for ({@link BootstrapPlanner#dropped}, rule 17). Online no pass makes the call: friends
 * ride on those relays.</li>
 * <li>{@link #forgetSoon}: each time the passes start over, toxcore forgets every stall, counts none for 60 s and pings
 * the connected relays (rule 19): a new network breaks every socket at once, which says nothing of any relay.</li>
 * </ul>
 * Both are tox calls, so both run on the tox thread (rule 20): a pass runs there already, and the forget goes through
 * {@link ToxThreadTasks}. The natives come in through {@link Natives}, so the JVM tests put their own in.
 * <p>
 * The load check: ART links a native method at its first call and throws UnsatisfiedLinkError there, before any native
 * code runs, when the library lacks its symbol (a prebuilt libjni-c-toxcore.so from before C2). The first call that
 * throws it turns C2 off: neither call is made again, and the passes go on as they did before C2.
 */
final class TcpRelayStalls
{
    /** MainActivity's natives of C2. Call them on the tox thread only. */
    interface Natives
    {
        /**
         * tox_khandaq_drop_stalled_tcp_relays: the keys of the first capacity / {@link TcpRelayStalls#KEY_BYTES}
         * relays it dropped are written from the start of the direct buffer, whatever its position.
         *
         * @return how many relays it dropped, also more than the buffer holds; -1 without a Tox
         */
        long drop(ByteBuffer droppedKeys);

        /** tox_khandaq_forget_tcp_relay_stalls. */
        void forget();
    }

    /** TOX_PUBLIC_KEY_SIZE. */
    static final int KEY_BYTES = 32;
    /**
     * The buffer has room for every relay of a pass's list, which are all the passes ever add (toxcore keeps one
     * connection per key), and for this many more that toxcore took elsewhere: from friends, and from the save.
     */
    static final int ROOM_BEYOND_THE_LIST = 64;
    /** A drop that reported more relays than that buffer held makes the next one hold as many, up to this. */
    static final int MAX_ROOM = 4096;
    /** The log and "Copy diagnostics" name a dropped relay by the first digits of its key, as the logs name keys. */
    static final int KEY_DIGITS_SAID = 8;

    /** What toxcore dropped at the start of a pass, for the log and "Copy diagnostics". */
    static final class Dropped
    {
        /** A pass that asked for no drop: the node was online, or C2 is off. */
        static final Dropped NOT_ASKED = new Dropped(-1, Collections.<String>emptyList());

        /** How many relays toxcore dropped, those it had no room to name too; -1 for a pass that asked for none. */
        final int count;
        /** The first {@link TcpRelayStalls#KEY_DIGITS_SAID} digits of the key of each relay toxcore named, in order. */
        final List<String> keys;

        Dropped(final int count, final List<String> keys)
        {
            this.count = count;
            this.keys = Collections.unmodifiableList(keys);
        }
    }

    private final BootstrapPlanner planner;
    private final Natives natives;
    private final ToxThreadTasks toxThread;
    private final Consumer<String> log;
    /** C2 is on: no call found the library without its natives (the load check). */
    private volatile boolean on = true;
    /** A start over asked for a forget that has not run yet. */
    private final AtomicBoolean forgetDue = new AtomicBoolean();
    /** Where toxcore writes the keys of the relays it drops; a direct buffer, replaced only by a larger one. */
    private ByteBuffer keys;
    /** The most relays one drop reported, so that the next one has room for as many ({@link #MAX_ROOM} at most). */
    private int mostDropped;

    /**
     * @param planner   rests the relays of the list that toxcore dropped
     * @param natives   toxcore's calls; MainActivity's, or a test's own
     * @param toxThread where the forget of a start over runs
     * @param log       hears that C2 is off, or that a call failed
     */
    TcpRelayStalls(final BootstrapPlanner planner, final Natives natives, final ToxThreadTasks toxThread,
                   final Consumer<String> log)
    {
        this.planner = planner;
        this.natives = natives;
        this.toxThread = toxThread;
        this.log = log;
    }

    /**
     * Rule 16, on the tox thread, at the start of a pass and before toxcore's report of the relays is read: offline,
     * toxcore drops the relays that keep stalling, and those of {@code nodes} rest (rule 17). A forget that a start
     * over asked for and that still waits in the queue comes first (rule 19).
     *
     * @param online the node's own connection is not none: then no drop
     * @param nodes  the nodes of the pass, as BootstrapPlanner.nodes gives them
     * @return what toxcore dropped; {@link Dropped#NOT_ASKED} online, with C2 off, without a Tox, or when the call
     * failed
     */
    synchronized Dropped drop(final boolean online, final List<BootstrapPlanner.Node> nodes, final long nowMs)
    {
        return drop(online, nodes, Collections.<String>emptySet(), nowMs);
    }

    /**
     * {@link #drop(boolean, List, long)}, a relay of the person's own nodes said as "custom" and never by its key
     * (KHANDAQ task 45, docs/NETWORK.md rule 59): one of {@code nodes} of the tier custom, or of {@code ownKeys}, which
     * holds those a pass could not take (a name not found yet).
     */
    synchronized Dropped drop(final boolean online, final List<BootstrapPlanner.Node> nodes, final Set<String> ownKeys,
                              final long nowMs)
    {
        // A start over on another thread came before this, and then its forget is made first, or comes after this read,
        // and then nothing dropped here rests: that start over lifts every rest (BootstrapPlanner#dropped).
        final long startOvers = planner.startOvers();
        forgetIfDue();
        if (online || !on)
        {
            return Dropped.NOT_ASKED;
        }
        final ByteBuffer buffer;
        final long reported;
        try
        {
            buffer = room(nodes.size());
            reported = natives.drop(buffer);
        }
        catch (UnsatisfiedLinkError e)
        {
            off(e);
            return Dropped.NOT_ASKED;
        }
        catch (Throwable t)
        {
            log.accept("drop failed: " + t);
            return Dropped.NOT_ASKED;
        }
        if (reported < 0L)
        {
            // No Tox: nothing was asked of toxcore.
            return Dropped.NOT_ASKED;
        }
        final int count = (int) Math.min(reported, Integer.MAX_VALUE);
        mostDropped = Math.max(mostDropped, Math.min(count, MAX_ROOM));

        final Set<String> listed = new HashSet<>();
        final Set<String> own = new HashSet<>();
        for (final BootstrapPlanner.Node n : nodes)
        {
            listed.add(n.key);
            if (BootstrapPlanner.TIER_CUSTOM.equals(n.tier))
            {
                own.add(n.key.toUpperCase(Locale.ROOT));
            }
        }
        for (final String k : ownKeys)
        {
            own.add(k.toUpperCase(Locale.ROOT));
        }
        final List<String> said = new ArrayList<>();
        final List<String> resting = new ArrayList<>();
        final byte[] key = new byte[KEY_BYTES];
        final int named = Math.min(count, buffer.capacity() / KEY_BYTES);
        for (int i = 0; i < named; i++)
        {
            // Absolute reads: toxcore writes from the start of the buffer and moves no position.
            for (int b = 0; b < KEY_BYTES; b++)
            {
                key[b] = buffer.get(i * KEY_BYTES + b);
            }
            final String hex = BaseEncoding.base16().encode(key);
            said.add(own.contains(hex) ? BootstrapPlanner.TIER_CUSTOM : hex.substring(0, KEY_DIGITS_SAID));
            // A relay toxcore took from a friend or from the save is none of the passes', which never add it: it does
            // not rest.
            if (listed.contains(hex))
            {
                resting.add(hex);
            }
        }
        planner.dropped(resting, nowMs, startOvers);
        return new Dropped(count, said);
    }

    /**
     * Rule 19, from any thread: the passes started over (BootstrapPlanner's start-over hook). toxcore forgets the
     * stalls on the tox thread, through the queue, or at the start of the next drop should that come first.
     */
    void forgetSoon()
    {
        forgetDue.set(true);
        toxThread.run("forget_tcp_relay_stalls", this::forgetIfDue);
    }

    /** On the tox thread: the forget that a start over asked for, unless a drop made it already. */
    private void forgetIfDue()
    {
        if (!forgetDue.getAndSet(false) || !on)
        {
            return;
        }
        try
        {
            natives.forget();
        }
        catch (UnsatisfiedLinkError e)
        {
            off(e);
        }
        catch (Throwable t)
        {
            log.accept("forget failed: " + t);
        }
    }

    /**
     * Room for the keys of every relay toxcore holds: each of the list, ROOM_BEYOND_THE_LIST more, and at least as many
     * as a drop ever reported. A direct buffer: toxcore writes through its address.
     */
    private ByteBuffer room(final int listed)
    {
        final int want = Math.min(Math.max(listed + ROOM_BEYOND_THE_LIST, mostDropped), MAX_ROOM);
        if (keys == null || keys.capacity() / KEY_BYTES < want)
        {
            keys = ByteBuffer.allocateDirect(want * KEY_BYTES);
        }
        return keys;
    }

    private void off(final UnsatisfiedLinkError e)
    {
        on = false;
        log.accept("off: the native library has no calls of C2 (" + e.getMessage() + ")");
    }
}
