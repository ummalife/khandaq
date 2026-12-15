package org.khandaq.messenger;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

/**
 * KHANDAQ (NOT-03, docs/WAKE.md section 3): the plan of one profile's wakes, as the reference
 * (tools/wake/build_wake_vectors.py, Plan) and the ports of iOS (OCTWakePlan) and the desktop (Air::Wake) have it: the
 * slots of W4 per contact from the newest thing that waits, W5's coalescing, W6's end, W7's answers, W8's one wake in
 * flight per contact, and W3's address that is alive and came within 180 days. Its facts come as they change; what it
 * remembers of a schedule lives in memory only (W9). Pure: no network, no clock, no storage. Times are Unix ms. Every
 * vector of tools/wake/wake_vectors.json runs against it (WakeVectorsTest).
 */
public final class WakePlan
{
    public static final long SECOND = 1000L;
    public static final long MINUTE = 60L * SECOND;
    public static final long HOUR = 60L * MINUTE;
    public static final long DAY = 24L * HOUR;

    /** W4: the slots after the newest thing that waits: at once, 45 s, 2, 5, 12 and 30 min, 1, 2, 4 and 6 h. */
    public static final long[] SLOTS_MS = {0L, 45L * SECOND, 2L * MINUTE, 5L * MINUTE, 12L * MINUTE, 30L * MINUTE, HOUR,
                                           2L * HOUR, 4L * HOUR, 6L * HOUR};
    /** W5: a slot reached less than this after a wake got through is used without a wake. */
    public static final long COALESCE_MS = 45L * SECOND;
    /** W7: no answer, the same slot again after this, doubling at each one in a row, at most BACKOFF_MAX_MS. */
    public static final long RETRY_MS = 60L * SECOND;
    /** W7: the first backoff of an address (429) or of the profile (401, 403), doubling at each one in a row. */
    public static final long BACKOFF_FIRST_MS = MINUTE;
    public static final long BACKOFF_MAX_MS = 2L * HOUR;
    /** W3: an address not sent again for this long is used no more. */
    public static final long ADDRESS_DAYS = 180L;

    /** W7: what an answer of the relay means; {@link #name} is the vectors' word for it. */
    public enum Meaning
    {
        /** 2xx: the slot is used. */
        THROUGH("through"),
        /** 429: this address waits 1 min, doubling, at most 2 h; the slot is kept. */
        ADDRESS_BACKOFF("address_backoff"),
        /** 401, 403: our signature; every wake of the profile waits 1 min, doubling, at most 2 h. */
        PROFILE_BACKOFF("profile_backoff"),
        /** 400, 404, 410: the relay does not know the address; nothing goes to it until a new packet 181. */
        DEAD("dead"),
        /** Any other status: the slot is used. */
        USED("used"),
        /** No answer (network, timeout, TLS refused, an answer over 8 KiB): the same slot again in 60 s. */
        NONE("none");

        public final String name;

        Meaning(final String name)
        {
            this.name = name;
        }
    }

    /** W7; a status below 0 is no answer. */
    public static Meaning meaningOf(final int status)
    {
        if (status >= 200 && status <= 299)
        {
            return Meaning.THROUGH;
        }
        if (status == 429)
        {
            return Meaning.ADDRESS_BACKOFF;
        }
        if (status == 401 || status == 403)
        {
            return Meaning.PROFILE_BACKOFF;
        }
        if (status == 400 || status == 404 || status == 410)
        {
            return Meaning.DEAD;
        }
        if (status < 0)
        {
            return Meaning.NONE;
        }
        return Meaning.USED;
    }

    /** 1 min for the first refusal in a row, doubling, at most 2 h. */
    public static long backoffMs(final int strikes)
    {
        return Math.min(BACKOFF_FIRST_MS << Math.min(Math.max(strikes, 1) - 1, 20), BACKOFF_MAX_MS);
    }

    /**
     * W7: how long the address waits after no answer, counting those in a row: 1 min, doubling, at most 2 h. A relay
     * out of reach for hours (blocked where the user is) is not asked once a minute for every contact that waits.
     */
    public static long missMs(final int misses)
    {
        return Math.min(RETRY_MS << Math.min(Math.max(misses, 1) - 1, 20), BACKOFF_MAX_MS);
    }

    /** The last slot reached since {@code newest}, never one missed before it; -1 for none. */
    public static int slotToSend(final long newest, final long now, final int nextSlot)
    {
        if (nextSlot < 0 || nextSlot >= SLOTS_MS.length)
        {
            return -1;
        }
        final long age = now - newest;
        if (age < SLOTS_MS[nextSlot])
        {
            return -1;
        }
        int slot = nextSlot;
        while (slot + 1 < SLOTS_MS.length && age >= SLOTS_MS[slot + 1])
        {
            slot++;
        }
        return slot;
    }

    private static final class Contact
    {
        boolean online;
        /** W1: the newest text of ours that waits for them, 0 for none. */
        long waiting;
        /** W1: Wait and call runs for them since, 0 for not. */
        long call;
        /** W3: when the address came, 0 for none. */
        long addressAt;
        boolean dead;

        // In memory only (W9).
        long newest;
        int nextSlot;
        boolean hasThrough;
        long lastThrough;
        // The address's waits (W7): a new message does not end them; an answer, a new packet 181 or a start does.
        int strikes;
        long blockedUntil;
        /** No answer, in a row. */
        int misses;
        long retryAt;
        /** W8: a wake of them is in flight, for pendingSlot (-1: outside the plan) of the episode of pendingNewest. */
        boolean inFlight;
        int pendingSlot;
        long pendingNewest;

        void forgetSchedule()
        {
            newest = 0;
            nextSlot = 0;
            hasThrough = false;
            lastThrough = 0;
            strikes = 0;
            blockedUntil = 0;
            misses = 0;
            retryAt = 0;
            inFlight = false;
        }
    }

    /** In the order of their keys, as the reference checks them. */
    private final TreeMap<String, Contact> people = new TreeMap<>();
    private boolean nodeOnline;
    private int authStrikes;
    private long authUntil;

    private Contact contact(final String key)
    {
        Contact contact = people.get(key);
        if (contact == null)
        {
            contact = new Contact();
            people.put(key, contact);
        }
        return contact;
    }

    /** W2: our own node is online. */
    public synchronized void setNodeOnline(final boolean online)
    {
        nodeOnline = online;
    }

    public synchronized boolean nodeOnline()
    {
        return nodeOnline;
    }

    /** W2: the contact is online for Tox (a live link counts). */
    public synchronized void setOnline(final String key, final boolean online)
    {
        contact(key).online = online;
    }

    /** W1: the newest text of ours that waits for the contact, 0 for none. */
    public synchronized void setWaitingSince(final String key, final long ms)
    {
        contact(key).waiting = ms;
    }

    /** W1: Wait and call runs for the contact since, 0 for not. */
    public synchronized void setCallSince(final String key, final long ms)
    {
        contact(key).call = ms;
    }

    /** W3: a packet 181 accepted at {@code ms}: the address lives again and its waits (W7) are gone. */
    public synchronized void addressCameAt(final String key, final long ms)
    {
        final Contact contact = contact(key);
        contact.addressAt = ms;
        contact.dead = false;
        contact.strikes = 0;
        contact.blockedUntil = 0;
        contact.misses = 0;
        contact.retryAt = 0;
    }

    /** W3 as kept across starts: when the address came (0: none) and whether the relay said it is dead. */
    public synchronized void setAddress(final String key, final long ms, final boolean dead)
    {
        final Contact contact = contact(key);
        contact.addressAt = ms;
        contact.dead = dead;
    }

    /** The contact removed or blocked: nothing of them stays. */
    public synchronized void removeContact(final String key)
    {
        people.remove(key);
    }

    /** A start of the app: what is in memory goes (W9); our node is offline until it says otherwise. */
    public synchronized void restart()
    {
        for (final Contact contact : people.values())
        {
            contact.forgetSchedule();
        }
        authStrikes = 0;
        authUntil = 0;
        nodeOnline = false;
    }

    /** The contacts the plan knows, in the order of their keys. */
    public synchronized List<String> contacts()
    {
        return new ArrayList<>(people.keySet());
    }

    private static boolean usable(final Contact contact, final long now)
    {
        return contact.addressAt != 0 && !contact.dead && now - contact.addressAt < ADDRESS_DAYS * DAY;
    }

    /** W3 at {@code now}: the contact has an address that is alive and came within 180 days. */
    public synchronized boolean canWake(final String key, final long now)
    {
        final Contact contact = people.get(key);
        return contact != null && usable(contact, now);
    }

    public synchronized boolean isDead(final String key)
    {
        final Contact contact = people.get(key);
        return contact != null && contact.dead;
    }

    /** The newest thing that waits for them, or 0 when the schedule ends (W6); a newer one starts the slots again. */
    private static long openEpisode(final Contact contact)
    {
        final long newest = Math.max(contact.waiting, contact.call);
        if (contact.online || newest == 0)
        {
            contact.newest = 0;
            contact.nextSlot = 0;
            return 0;
        }
        if (newest > contact.newest)
        {
            contact.newest = newest;
            contact.nextSlot = 0;
        }
        return newest;
    }

    /**
     * The next contact a wake is due for at {@code now}, in the order of their keys, or null. Its wake is then in
     * flight (W8: it is due for nothing more) until {@link #answer}.
     */
    public synchronized String nextDueAt(final long now)
    {
        for (final java.util.Map.Entry<String, Contact> entry : people.entrySet())
        {
            final Contact contact = entry.getValue();
            if (contact.inFlight)
            {
                continue;
            }
            if (openEpisode(contact) == 0 || !nodeOnline || !usable(contact, now))
            {
                continue;
            }
            if (now < authUntil || now < contact.blockedUntil || now < contact.retryAt)
            {
                continue;
            }
            final int slot = slotToSend(contact.newest, now, contact.nextSlot);
            if (slot < 0)
            {
                continue;
            }
            // W5: the relay would coalesce it.
            if (contact.hasThrough && now - contact.lastThrough < COALESCE_MS)
            {
                contact.nextSlot = slot + 1;
                continue;
            }
            contact.inFlight = true;
            contact.pendingSlot = slot;
            contact.pendingNewest = contact.newest;
            return entry.getKey();
        }
        return null;
    }

    /** The answer of the wake in flight for the contact. */
    public synchronized void answer(final String key, final Meaning meaning, final long now)
    {
        final Contact contact = people.get(key);
        if (contact == null || !contact.inFlight)
        {
            return;
        }
        contact.inFlight = false;
        // A slot of an episode that ended or began again meanwhile moves nothing of the new one.
        final boolean sameEpisode = contact.pendingSlot >= 0 && contact.newest == contact.pendingNewest;
        if (meaning != Meaning.NONE)
        {
            // An answer: the relay is there, the waits of no answer end.
            contact.misses = 0;
            contact.retryAt = 0;
        }
        switch (meaning)
        {
            case THROUGH:
                if (sameEpisode)
                {
                    contact.nextSlot = contact.pendingSlot + 1;
                }
                contact.hasThrough = true;
                contact.lastThrough = now;
                contact.strikes = 0;
                authStrikes = 0;
                break;
            case USED:
                if (sameEpisode)
                {
                    contact.nextSlot = contact.pendingSlot + 1;
                }
                break;
            case ADDRESS_BACKOFF:
                contact.strikes++;
                contact.blockedUntil = now + backoffMs(contact.strikes);
                break;
            case PROFILE_BACKOFF:
                authStrikes++;
                authUntil = now + backoffMs(authStrikes);
                break;
            case DEAD:
                contact.dead = true;
                break;
            case NONE:
                // The address's, as 429's: it holds a wake outside the plan and a new message too.
                contact.misses++;
                contact.retryAt = now + missMs(contact.misses);
                break;
        }
    }

    /**
     * Whether a wake outside the plan (a file, a reaction, a group, a call) may go to the contact at {@code now}: a
     * usable address, our node online, no backoff, no wait after no answer and no wake in flight.
     */
    public synchronized boolean mayWakeOutsideThePlan(final String key, final long now)
    {
        final Contact contact = people.get(key);
        return contact != null && !contact.inFlight && nodeOnline && usable(contact, now) && now >= authUntil
               && now >= contact.blockedUntil && now >= contact.retryAt;
    }

    /** Such a wake goes: it is in flight (W8) until {@link #answer}, which moves no slot for it. */
    public synchronized void beginWakeOutsideThePlan(final String key)
    {
        final Contact contact = contact(key);
        contact.inFlight = true;
        contact.pendingSlot = -1;
        contact.pendingNewest = contact.newest;
    }

    /** The earliest time after {@code now} at which a check could wake somebody, or -1 for none until a fact changes. */
    public synchronized long nextCheckAfter(final long now)
    {
        long best = -1;
        for (final Contact contact : people.values())
        {
            if (contact.inFlight || contact.online || Math.max(contact.waiting, contact.call) == 0 || !nodeOnline
                || !usable(contact, now))
            {
                continue;
            }
            if (contact.newest == 0 || contact.nextSlot >= SLOTS_MS.length)
            {
                continue;
            }
            long at = Math.max(Math.max(contact.newest + SLOTS_MS[contact.nextSlot], contact.retryAt),
                               Math.max(contact.blockedUntil, authUntil));
            at = Math.max(at, now + 1);
            if (best < 0 || at < best)
            {
                best = at;
            }
        }
        return best;
    }
}
