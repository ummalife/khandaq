package com.zoffcc.applications.trifa;

import android.util.Log;

import com.zoffcc.applications.sorm.Message;

import org.khandaq.messenger.WakeAddress;
import org.khandaq.messenger.WakePlan;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static com.zoffcc.applications.trifa.TrifaToxService.orma;

/**
 * KHANDAQ (NOT-03, docs/WAKE.md section 3): the wakes of the profile by the contract, as iOS's OCTWakeService has them.
 * WakePlan's slots per contact for a text of ours that waits and for Wait and call (W1 to W9), the answers of W7 kept
 * in the address book (WakeAddressBook), W8 for the whole profile (at most two wakes in flight, one started a second)
 * and the wakes outside the plan (a file, a reaction, a group's message, a call: one each, with W7 and W8). Every
 * request goes the way of the profile's network (HelperFriend.send_wake_request: through its proxy, nowhere while the
 * network is held). Its own thread decides; the requests run on two more. It replaces the two loops of before
 * (resend_push_for_v3_messages and the one wake per unsent text), whose slots per message, kept in sent_push, are not
 * read: after an update, a contact whose texts still wait gets one wake for the last slot their newest text reached
 * (W9), not one per slot or per message.
 */
final class WakeService
{
    private static final String TAG = "trifa.WakeService";

    /** W8: wakes in flight at most, for the whole profile. */
    static final int MOST_IN_FLIGHT = 2;
    /** W8: one wake started a second at most. */
    static final long START_GAP_MS = 1000L;
    /** A poke waits this long: the row of a text is written by then, and a burst of events makes one check. */
    static final long POKE_DELAY_MS = 300L;

    /** What a check knows of one contact now. */
    static final class Fact
    {
        final String key;
        final boolean online;
        /** The newest text of ours that waits for them (ms), 0 for none. */
        final long waitingSince;
        /** Their address as kept (FriendList.push_url), or null. */
        final String address;

        Fact(final String key, final boolean online, final long waitingSince, final String address)
        {
            this.key = key;
            this.online = online;
            this.waitingSince = waitingSince;
            this.address = address;
        }
    }

    /** The world the service reads and acts on: the app's (AndroidWorld), or a test's. */
    interface World
    {
        /** The contacts with a text of ours that waits (W1), and those of {@code keys}. */
        List<Fact> facts(Set<String> keys);

        /** W2: our own node is online. */
        boolean nodeOnline();

        /** The push service is on (Settings): off, no wake at all. */
        boolean pushOn();

        /** The preview of the text of ours sent at {@code sentMs} to the contact, or null. */
        PushPreviewSender.Preview textPreview(String key, long sentMs);

        /** KHANDAQ (W10): the call preview for the contact under the call's event id, or null. */
        PushPreviewSender.Preview callPreview(String key, String callEventId);

        /** One request, blocking: the relay's status, or -1 for none (network, timeout, TLS, the network held). */
        int send(String address, PushPreviewSender.Preview preview);

        long now();

        void log(String line);
    }

    /** The service's own thread: tasks in order, some at a time. */
    interface Loop
    {
        void post(Runnable task);

        void postAt(long atMs, Runnable task);
    }

    /** Where a request runs while it is in flight. */
    interface Senders
    {
        void submit(Runnable task);
    }

    /** A wake outside the plan, waiting for W8, with what runs as it starts. */
    private static final class Once
    {
        final String key;
        final Supplier<PushPreviewSender.Preview> preview;
        final List<Runnable> going = new ArrayList<>(1);

        Once(final String key, final Supplier<PushPreviewSender.Preview> preview)
        {
            this.key = key;
            this.preview = preview;
        }
    }

    private static volatile WakeService app;

    /** The app's service, made at the first use. */
    static WakeService get()
    {
        WakeService service = app;
        if (service == null)
        {
            synchronized (WakeService.class)
            {
                service = app;
                if (service == null)
                {
                    service = new WakeService(WakeAddressBook.profileBook(), new AndroidWorld(), executorLoop(),
                                              executorSenders());
                    app = service;
                }
            }
        }
        return service;
    }

    /** A test's service in place of the app's; null: the app's again, made at the next use. */
    static void useForTest(final WakeService service)
    {
        synchronized (WakeService.class)
        {
            app = service;
        }
    }

    private final WakePlan plan = new WakePlan();
    private final WakeAddressBook book;
    private final World world;
    private final Loop loop;
    private final Senders senders;
    private final AtomicBoolean pokeQueued = new AtomicBoolean(false);

    // On the loop's thread only.
    private final Map<String, Long> calls = new HashMap<>();
    /** W10: the event id of each Wait and call, one for all its wakes. */
    private final Map<String, String> callIds = new HashMap<>();
    private final Map<String, String> addresses = new HashMap<>();
    private final Map<String, Long> waiting = new HashMap<>();
    private final Set<String> inFlight = new HashSet<>();
    /** W8: requests asked before the last restart and not back yet: their places count, their answers do not. */
    private int inFlightBefore;
    /** Which run of the schedule a request was asked in: a restart begins a new one. */
    private long epoch;
    private final ArrayDeque<Once> once = new ArrayDeque<>();
    private long lastStart;
    private long timerGeneration;
    private boolean authRefusalSaid;

    WakeService(final WakeAddressBook book, final World world, final Loop loop, final Senders senders)
    {
        this.book = book;
        this.world = world;
        this.loop = loop;
        this.senders = senders;
    }

    // ---------------------------------------------------------------------------------------------- any thread

    /** Something changed (a text waits, a link changed, our node came online): a check soon. */
    void poke()
    {
        if (pokeQueued.compareAndSet(false, true))
        {
            loop.postAt(world.now() + POKE_DELAY_MS, () -> {
                pokeQueued.set(false);
                check();
            });
        }
    }

    /** Wait and call for the contact begins now. A null key, of no contact, does nothing in any of these. */
    void startCall(final String key)
    {
        if (key == null)
        {
            return;
        }
        final String callId = PushPreviewSender.newCallEventId();
        loop.post(() -> {
            calls.put(key, world.now());
            callIds.put(key, callId);
            check();
        });
    }

    /** Wait and call for the contact ends: its wakes end with it (W6). */
    void stopCall(final String key)
    {
        if (key == null)
        {
            return;
        }
        loop.post(() -> {
            callIds.remove(key);
            if (calls.remove(key) != null)
            {
                check();
            }
        });
    }

    /**
     * KHANDAQ (NOT-03, docs/WAKE.md W10): a call that starts to the contact while they are online wakes their phone
     * once, at once, with the call preview under an event id of its own: outside the plan, held by W3, W7 and W8 and
     * not by their being online.
     */
    void wakeForCall(final String key)
    {
        if (key == null)
        {
            return;
        }
        final String callId = PushPreviewSender.newCallEventId();
        wakeOnce(key, () -> world.callPreview(key, callId));
    }

    /** One wake outside the plan (a file, a reaction, a group's message, a call), its preview made when it goes. */
    void wakeOnce(final String key, final Supplier<PushPreviewSender.Preview> preview)
    {
        wakeOnce(key, preview, null);
    }

    /**
     * The same; {@code going}, when not null, runs on this loop as the wake starts. One that cannot go now (our node
     * offline, no usable address, a backoff: W2, W3, W7) is dropped without it, so a caller that asks again until it
     * went (the file pass, every 4 s) counts its wake only then. Such an ask while one of the contact's waits for W8
     * joins it: one wake for both.
     */
    void wakeOnce(final String key, final Supplier<PushPreviewSender.Preview> preview, final Runnable going)
    {
        if (key == null)
        {
            return;
        }
        loop.post(() -> {
            if (going != null)
            {
                for (final Once waiting : once)
                {
                    if (waiting.key.equals(key) && !waiting.going.isEmpty())
                    {
                        waiting.going.add(going);
                        return;
                    }
                }
            }
            final Once o = new Once(key, preview);
            if (going != null)
            {
                o.going.add(going);
            }
            once.add(o);
            check();
        });
    }

    /** A packet 181 of the contact accepted (A8): the address lives again; {@code changed}: another one than before. */
    void addressCame(final String key, final boolean changed)
    {
        if (key == null)
        {
            return;
        }
        loop.post(() -> {
            book.addressCame(key, changed, world.now());
            plan.addressCameAt(key, book.addressAt(key));
            check();
        });
    }

    /** The contact removed: nothing of their address or schedule stays. */
    void forget(final String key)
    {
        if (key == null)
        {
            return;
        }
        loop.post(() -> {
            book.forget(key);
            plan.removeContact(key);
            calls.remove(key);
            addresses.remove(key);
            waiting.remove(key);
        });
    }

    /** The profile's Tox starts (again): what is in memory goes (W9); the book is read again. */
    void restart()
    {
        loop.post(() -> {
            plan.restart();
            // W8 counts the requests of before until they come back; nothing of their answers counts (W9).
            inFlightBefore += inFlight.size();
            inFlight.clear();
            epoch++;
            once.clear();
            calls.clear();
            timerGeneration++;
            authRefusalSaid = false;
            book.reload();
            check();
        });
    }

    /**
     * Whether a wake can go to the contact at {@code address} (the words of a wait, D5): the push service on, an
     * address of the contract, alive, and younger than 180 days.
     */
    boolean canWake(final String key, final String address)
    {
        if (!world.pushOn() || (key == null) || (WakeAddress.of(address) == null) || book.isDead(key))
        {
            return false;
        }
        final long at = book.addressAt(key);
        return (at == 0L) || (world.now() - at < WakePlan.ADDRESS_DAYS * WakePlan.DAY);
    }

    // ---------------------------------------------------------------------------------------------- the loop

    private void check()
    {
        final long now = world.now();
        if (!world.pushOn())
        {
            once.clear();
            return;
        }
        final Set<String> keys = new HashSet<>(calls.keySet());
        for (final Once o : once)
        {
            keys.add(o.key);
        }
        plan.setNodeOnline(world.nodeOnline());
        final Set<String> seen = new HashSet<>();
        for (final Fact fact : world.facts(keys))
        {
            seen.add(fact.key);
            plan.setOnline(fact.key, fact.online);
            plan.setWaitingSince(fact.key, fact.waitingSince);
            final Long call = calls.get(fact.key);
            plan.setCallSince(fact.key, (call == null) ? 0L : call);
            waiting.put(fact.key, fact.waitingSince);
            if (WakeAddress.of(fact.address) != null)
            {
                plan.setAddress(fact.key, book.addressAtOrFirstSeen(fact.key, now), book.isDead(fact.key));
                addresses.put(fact.key, fact.address);
            }
            else
            {
                plan.setAddress(fact.key, 0L, false);
                addresses.remove(fact.key);
            }
        }
        // Nothing waits any more for a contact the facts no longer name (W6).
        for (final String key : plan.contacts())
        {
            if (!seen.contains(key))
            {
                plan.setWaitingSince(key, 0L);
                plan.setCallSince(key, 0L);
                waiting.remove(key);
            }
        }
        final long later = start(now);
        if (inFlight.size() + inFlightBefore >= MOST_IN_FLIGHT)
        {
            // An answer checks again (W8): no timer while every place in flight is taken.
            return;
        }
        // W8's second between two starts, else the plan's next slot, retry or end of a backoff.
        final long at = (later > 0L) ? later : plan.nextCheckAfter(now);
        if (at >= 0L)
        {
            final long generation = ++timerGeneration;
            loop.postAt(at, () -> {
                if (generation == timerGeneration)
                {
                    check();
                }
            });
        }
    }

    /** The wakes that may go now, as W8 lets them; the time W8 lets the next one go, or 0. */
    private long start(final long now)
    {
        while (inFlight.size() + inFlightBefore < MOST_IN_FLIGHT)
        {
            if ((lastStart != 0L) && (now - lastStart < START_GAP_MS))
            {
                return lastStart + START_GAP_MS;
            }
            final Once next = nextOnce(now);
            if (next != null)
            {
                plan.beginWakeOutsideThePlan(next.key);
                send(next.key, next.preview, now);
                for (final Runnable going : next.going)
                {
                    try
                    {
                        going.run();
                    }
                    catch (RuntimeException e)
                    {
                        world.log("wake: what runs as a wake starts failed: " + e.getClass().getSimpleName());
                    }
                }
                continue;
            }
            final String key = plan.nextDueAt(now);
            if (key == null)
            {
                return 0L;
            }
            final Long since = waiting.get(key);
            final long sentMs = (since == null) ? 0L : since;
            final Long call = calls.get(key);
            // The newest thing that waits shows (docs/PUSH_PREVIEWS.md): a text, or Wait and call's call (W10), with
            // one event id for all the wakes of that wait.
            final boolean text = (sentMs > 0L) && (sentMs >= ((call == null) ? 0L : call));
            final String callId = callIds.get(key);
            send(key, text ? () -> world.textPreview(key, sentMs)
                           : (callId != null) ? () -> world.callPreview(key, callId) : null, now);
        }
        return 0L;
    }

    /** The first wake outside the plan that may go now; one that cannot go at all is dropped, one in flight waits. */
    private Once nextOnce(final long now)
    {
        final Iterator<Once> each = once.iterator();
        while (each.hasNext())
        {
            final Once o = each.next();
            if (inFlight.contains(o.key))
            {
                continue;
            }
            each.remove();
            if (plan.mayWakeOutsideThePlan(o.key, now))
            {
                return o;
            }
        }
        return null;
    }

    private void send(final String key, final Supplier<PushPreviewSender.Preview> preview, final long now)
    {
        final String address = addresses.get(key);
        final long asked = epoch;
        inFlight.add(key);
        lastStart = now;
        senders.submit(() -> {
            int status = -1;
            try
            {
                status = world.send(address, (preview == null) ? null : preview.get());
            }
            catch (RuntimeException e)
            {
                world.log("wake: the request failed: " + e.getClass().getSimpleName());
            }
            final int answer = status;
            loop.post(() -> answered(key, answer, asked));
        });
    }

    private void answered(final String key, final int status, final long asked)
    {
        if (asked != epoch)
        {
            // Asked before a restart: its place in W8 is free again, nothing of its answer counts.
            inFlightBefore = Math.max(0, inFlightBefore - 1);
            check();
            return;
        }
        if (!inFlight.remove(key))
        {
            return;
        }
        final long now = world.now();
        final WakePlan.Meaning meaning = WakePlan.meaningOf(status);
        plan.answer(key, meaning, now);
        if (meaning == WakePlan.Meaning.DEAD)
        {
            book.markDead(key);
            world.log("wake: the relay does not know an address (" + status + "), nothing goes to it until a new one");
        }
        else if (meaning == WakePlan.Meaning.PROFILE_BACKOFF)
        {
            if (!authRefusalSaid)
            {
                world.log("wake: the relay refused our signature (" + status + "), every wake of the profile waits");
            }
            authRefusalSaid = true;
        }
        else if (meaning == WakePlan.Meaning.THROUGH)
        {
            authRefusalSaid = false;
        }
        check();
    }

    // ---------------------------------------------------------------------------------------------- the app's world

    private static Loop executorLoop()
    {
        final ScheduledExecutorService thread = Executors.newSingleThreadScheduledExecutor(task -> {
            final Thread t = new Thread(task, "khandaq-wakes");
            t.setDaemon(true);
            return t;
        });
        return new Loop()
        {
            @Override
            public void post(final Runnable task)
            {
                thread.execute(guarded(task));
            }

            @Override
            public void postAt(final long atMs, final Runnable task)
            {
                thread.schedule(guarded(task), Math.max(0L, atMs - System.currentTimeMillis()), TimeUnit.MILLISECONDS);
            }
        };
    }

    private static Senders executorSenders()
    {
        final ExecutorService threads = Executors.newFixedThreadPool(MOST_IN_FLIGHT, task -> {
            final Thread t = new Thread(task, "khandaq-wake-request");
            t.setDaemon(true);
            return t;
        });
        return task -> threads.execute(guarded(task));
    }

    private static Runnable guarded(final Runnable task)
    {
        return () -> {
            try
            {
                task.run();
            }
            catch (RuntimeException e)
            {
                Log.i(TAG, "wake: " + e.getClass().getSimpleName());
            }
        };
    }

    /** The profile's facts from its database and Tox, and its requests through HelperFriend.send_wake_request. */
    static final class AndroidWorld implements World
    {
        @Override
        public List<Fact> facts(final Set<String> keys)
        {
            final List<Fact> out = new ArrayList<>();
            if (orma == null)
            {
                return out;
            }
            final Map<String, Long> newest = newestWaitingTexts();
            final Set<String> named = new TreeSet<>(newest.keySet());
            named.addAll(keys);
            for (final String key : named)
            {
                if (orma.selectFromFriendList().tox_public_key_stringEq(key).count() == 0)
                {
                    continue;
                }
                final long number = HelperFriend.tox_friend_by_public_key__wrapper(key);
                final boolean online = (number >= 0) && (HelperFriend.is_friend_online_real(number) != 0);
                final Long since = newest.get(key);
                out.add(new Fact(key, online, (since == null) ? 0L : since, HelperRelay.get_pushurl_for_friend(key)));
            }
            return out;
        }

        @Override
        public boolean nodeOnline()
        {
            return HelperGroup.own_node_online_now();
        }

        @Override
        public boolean pushOn()
        {
            return MainActivity.PREF__use_push_service;
        }

        @Override
        public PushPreviewSender.Preview textPreview(final String key, final long sentMs)
        {
            return PushPreviewSender.forMessageWake(key, sentMs);
        }

        @Override
        public PushPreviewSender.Preview callPreview(final String key, final String callEventId)
        {
            return PushPreviewSender.forCallWake(key, callEventId);
        }

        @Override
        public int send(final String address, final PushPreviewSender.Preview preview)
        {
            return HelperFriend.send_wake_request(address, preview);
        }

        @Override
        public long now()
        {
            return System.currentTimeMillis();
        }

        @Override
        public void log(final String line)
        {
            Log.i(TAG, line);
        }
    }

    /**
     * W1: per contact, the newest text of ours that waits for them: an outgoing text without its receipt, whether it
     * could not go yet or went without one. Every one counts, as on iOS (wakeFactsWithKeys): a part of a long text or
     * a caption too, since one schedule per contact (W4) no longer multiplies wakes by messages; sent_push, which
     * kept them out of the wakes of the passes of before, is not read.
     */
    static Map<String, Long> newestWaitingTexts()
    {
        final Map<String, Long> newest = new HashMap<>();
        // KHANDAQ (ANR, 16.12.2026): by index_transit_on_Message (schema 10256), not by the index of
        // TRIFA_MESSAGE_TYPE, which holds nearly every row of Message.
        final List<Message> rows = orma.selectFromMessage().
                directionInTransitEq(1).
                TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_TYPE_TEXT.value).
                readEq(false).
                toList();
        if (rows == null)
        {
            return newest;
        }
        for (final Message m : rows)
        {
            if (m.tox_friendpubkey == null)
            {
                continue;
            }
            final Long before = newest.get(m.tox_friendpubkey);
            if ((before == null) || (m.sent_timestamp > before))
            {
                newest.put(m.tox_friendpubkey, m.sent_timestamp);
            }
        }
        return newest;
    }
}
