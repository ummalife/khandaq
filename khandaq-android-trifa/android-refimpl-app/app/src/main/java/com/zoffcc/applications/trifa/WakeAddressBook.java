package com.zoffcc.applications.trifa;

import org.khandaq.messenger.WakePlan;

import java.util.Map;
import java.util.TreeMap;

/**
 * KHANDAQ (NOT-03, docs/WAKE.md section 2): what a profile keeps of each contact's address besides the address itself
 * (FriendList.push_url): when it came, for the 180 days of W3, and whether the relay said it is dead (W7). One entry of
 * the profile's database (TRIFADatabaseGlobalsNew, "wake_address_book"), so encrypted as the profile is, never in a
 * backup (which names the entries it carries) nor in a log. The time is written when the address changes, when it was
 * dead, and at most once a day otherwise, so that a contact who sends the same packet again and again writes nothing.
 * A contact removed is forgotten.
 */
final class WakeAddressBook
{
    static final String KEY = "wake_address_book";

    /** Where the book lives: the profile's database, or a test's string. */
    interface Store
    {
        String load();

        void save(String text);
    }

    private final Store store;
    /** The contact's key: {when the address came (ms), 1 when it is dead}. */
    private final Map<String, long[]> entries = new TreeMap<>();
    private boolean loaded;

    WakeAddressBook(final Store store)
    {
        this.store = store;
    }

    /** The book of the profile open now. */
    static WakeAddressBook profileBook()
    {
        return new WakeAddressBook(new Store()
        {
            @Override
            public String load()
            {
                return HelperGeneric.get_g_opts(KEY);
            }

            @Override
            public void save(final String text)
            {
                HelperGeneric.set_g_opts(KEY, text);
            }
        });
    }

    /** Read again from the store at the next use (another profile, or a start). */
    synchronized void reload()
    {
        entries.clear();
        loaded = false;
    }

    private void load()
    {
        if (loaded)
        {
            return;
        }
        loaded = true;
        final String text = store.load();
        if (text == null)
        {
            return;
        }
        for (final String line : text.split("\n"))
        {
            final String[] parts = line.split(" ");
            if (parts.length != 3)
            {
                continue;
            }
            try
            {
                entries.put(parts[0], new long[]{Long.parseLong(parts[1]), Long.parseLong(parts[2])});
            }
            catch (NumberFormatException ignored)
            {
                // A line this version did not write: left out.
            }
        }
    }

    private void save()
    {
        final StringBuilder text = new StringBuilder();
        for (final Map.Entry<String, long[]> entry : entries.entrySet())
        {
            text.append(entry.getKey()).append(' ').append(entry.getValue()[0]).append(' ')
                .append(entry.getValue()[1]).append('\n');
        }
        store.save(text.toString());
    }

    /** When the contact's address came (ms), 0 when the book holds none. */
    synchronized long addressAt(final String key)
    {
        load();
        final long[] entry = entries.get(key);
        return (entry == null) ? 0L : entry[0];
    }

    synchronized boolean isDead(final String key)
    {
        load();
        final long[] entry = entries.get(key);
        return (entry != null) && (entry[1] != 0L);
    }

    /** A packet 181 accepted at {@code now}: alive again; the time written when changed, when it was dead or a day old. */
    synchronized void addressCame(final String key, final boolean changed, final long now)
    {
        load();
        final long[] entry = entries.get(key);
        if ((entry == null) || changed || (entry[1] != 0L) || (now - entry[0] >= WakePlan.DAY))
        {
            entries.put(key, new long[]{now, 0L});
            save();
        }
    }

    /** An address the book did not hold yet, kept before the book existed: its time is {@code now}. */
    synchronized long addressAtOrFirstSeen(final String key, final long now)
    {
        load();
        final long[] entry = entries.get(key);
        if (entry == null)
        {
            entries.put(key, new long[]{now, 0L});
            save();
            return now;
        }
        return entry[0];
    }

    /** The relay said 400, 404 or 410: nothing goes to the address until a new packet 181. */
    synchronized void markDead(final String key)
    {
        load();
        final long[] entry = entries.get(key);
        if ((entry != null) && (entry[1] == 0L))
        {
            entry[1] = 1L;
            save();
        }
    }

    /** The contact removed: nothing of their address stays. */
    synchronized void forget(final String key)
    {
        load();
        if (entries.remove(key) != null)
        {
            save();
        }
    }
}
