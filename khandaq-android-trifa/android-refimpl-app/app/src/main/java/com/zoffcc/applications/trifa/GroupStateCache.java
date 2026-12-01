package com.zoffcc.applications.trifa;

import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

/**
 * KHANDAQ (power, task 10, P2): whether we left a group and whether it is active, from memory instead of a GroupDB
 * SELECT. The tox loop asked both for every group several times an iteration (maintain_all_groups and
 * needs_fast_group_iterate, every 20 ms while a public group was active), each a SQLCipher read and a row copy.
 *
 * <p>An entry keeps the database it was read from and the write count of GroupDB it was read at
 * (OrmaDatabase.group_db_writes, bumped after every write of that table and of any raw SQL). Any later write, or
 * another database, reads the row again; nothing has to remember to forget an entry. The caller takes the count
 * before the read, so a write that lands during the read leaves an entry that is stale at once, never one that is
 * wrong and current.
 */
final class GroupStateCache
{
    /** More ids than any profile has groups: only ids nobody has (an invite's, a typo's) could fill it. */
    static final int MAX_ENTRIES = 256;

    static final class State
    {
        /** No row for the group: neither left nor active, as the queries answered. */
        static final State NO_ROW = new State(false, false);

        final boolean weLeft;
        final boolean active;
        /** KHANDAQ (inbox #105): GroupDB.privacy_state, which the group's numbers ask at every read of its members. */
        final int privacy;

        State(final boolean weLeft, final boolean active)
        {
            this(weLeft, active, AirGroupModel.PRIVACY_UNKNOWN);
        }

        State(final boolean weLeft, final boolean active, final int privacy)
        {
            this.weLeft = weLeft;
            this.active = active;
            this.privacy = privacy;
        }
    }

    interface Loader
    {
        /** The row's state, null when there is no row. The key is the id in lower case. */
        State load(String key) throws Exception;
    }

    private static final class Entry
    {
        final Object db;
        final long writes;
        final State state;

        Entry(final Object db, final long writes, final State state)
        {
            this.db = db;
            this.writes = writes;
            this.state = state;
        }
    }

    private final ConcurrentHashMap<String, Entry> entries = new ConcurrentHashMap<>();

    /**
     * The state of the group, read again unless an entry was read from {@code db} at {@code writes}. A loader that
     * throws stores nothing and the throwable goes on, so the callers answer as they did when their query failed.
     *
     * @param writes the write count of GroupDB, taken by the caller before this call
     */
    State get(final Object db, final long writes, final String groupIdentifier, final Loader loader) throws Exception
    {
        final String key = groupIdentifier.toLowerCase(Locale.ROOT);
        final Entry entry = entries.get(key);
        if ((entry != null) && (entry.db == db) && (entry.writes == writes))
        {
            return entry.state;
        }
        final State loaded = loader.load(key);
        final State state = (loaded == null) ? State.NO_ROW : loaded;
        if (entries.size() >= MAX_ENTRIES)
        {
            entries.clear();
        }
        entries.put(key, new Entry(db, writes, state));
        return state;
    }

    int size()
    {
        return entries.size();
    }
}
