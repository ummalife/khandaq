package com.zoffcc.applications.trifa;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * KHANDAQ (inbox #74, spec D1): the keys this profile has had in each group.
 *
 * <p>NGC gives a member a new key pair at every join. After a leave and a rejoin the members hand the group's history
 * over again (history sync), our own old texts with it, and those name the key we had when we sent them. The chat
 * showed them as a stranger's, a member "not in the group now". The keys we had are kept here: a text relayed under
 * one of them is ours when the ledger of what we sent proves it (OwnSentLedger.classify) and nobody's otherwise, and no
 * member list, mention or author menu takes such a key for another member.
 *
 * <p>Per group by its chat id, never its number, which toxcore gives anew. A key is noted when the group is created,
 * joined or joined again, at every start for every group we are in, and with every text we send; the keys of our own
 * rows in the history are taken once (OwnSentLedger.backfill). The newest {@link #MAX_KEYS_PER_GROUP} of a group are
 * kept, in one g_opts row per group (#244: no table of its own, no migration). A leave and a chat deleted leave the
 * row: it goes only with the profile.
 *
 * <p>The decisions are pure and unit-tested (OwnSentLedgerTest). The row is written on OwnSentLedger's writer thread,
 * never on the UI thread, and only when the list changes, which is once per join.
 */
final class OwnGroupKeys
{
    /** kqownkeys_&lt;chat id&gt;: our keys in the group as lowercase hex, the newest first, comma separated. */
    static final String G_OPTS_PREFIX = "kqownkeys_";
    static final int MAX_KEYS_PER_GROUP = 32;

    /** The rows as read this run, by lowercase chat id: lists nobody changes. */
    private static final Map<String, List<String>> READ = new ConcurrentHashMap<>();

    private OwnGroupKeys()
    {
    }

    // ---------------------------------------------------------------- pure decisions (unit-tested)

    /** A group key or a chat id as stored: 64 hex characters in lowercase, or null for anything else. */
    static String normalized(final String key)
    {
        if (key == null)
        {
            return null;
        }
        final String trimmed = key.trim();
        return GroupPeerKeys.isKey(trimmed) ? trimmed.toLowerCase(Locale.ROOT) : null;
    }

    /** The keys a row holds, the newest first: each once, nothing that is not a key, at most the cap. */
    static List<String> decode(final String stored)
    {
        final List<String> keys = new ArrayList<>();
        if (stored == null || stored.isEmpty())
        {
            return keys;
        }
        for (final String part : stored.split(","))
        {
            final String key = normalized(part);
            if (key != null && !keys.contains(key))
            {
                keys.add(key);
                if (keys.size() >= MAX_KEYS_PER_GROUP)
                {
                    break;
                }
            }
        }
        return keys;
    }

    static String encode(final List<String> keys)
    {
        return String.join(",", keys);
    }

    /**
     * The list with {@code key} as the newest: first, and once. The oldest go past the cap. Anything that is not a
     * key leaves the list as it is.
     */
    static List<String> withNewest(final List<String> keys, final String key)
    {
        final String k = normalized(key);
        final List<String> out = new ArrayList<>();
        if (k == null)
        {
            out.addAll(keys);
            return out;
        }
        out.add(k);
        for (final String old : keys)
        {
            if (out.size() >= MAX_KEYS_PER_GROUP)
            {
                break;
            }
            if (!old.equals(k))
            {
                out.add(old);
            }
        }
        return out;
    }

    /**
     * The list with {@code key} as the oldest, when it is not in it yet: a key our rows in the history name is older
     * than any noted since. A full list takes no more.
     */
    static List<String> withOldest(final List<String> keys, final String key)
    {
        final String k = normalized(key);
        final List<String> out = new ArrayList<>(keys);
        if (k != null && !out.contains(k) && out.size() < MAX_KEYS_PER_GROUP)
        {
            out.add(k);
        }
        return out;
    }

    /**
     * Whether {@code candidate} is one of our keys in the group and not the one we have there now. With no key now
     * (the group is not in toxcore: we left it, or it is not loaded yet) every key we had is a previous one.
     */
    static boolean isPrevious(final List<String> ownKeys, final String currentKey, final String candidate)
    {
        final String k = normalized(candidate);
        if (k == null || ownKeys == null || !ownKeys.contains(k))
        {
            return false;
        }
        final String current = normalized(currentKey);
        return current == null || !current.equals(k);
    }

    // ---------------------------------------------------------------- the row

    /** The row of a group, null for anything that is not a chat id. */
    static String rowKey(final String groupIdentifier)
    {
        final String group = normalized(groupIdentifier);
        return (group == null) ? null : G_OPTS_PREFIX + group;
    }

    /** Our keys in the group, the newest first; empty when there are none or no database is open. */
    static List<String> keysOf(final String groupIdentifier)
    {
        final String row = rowKey(groupIdentifier);
        if (row == null)
        {
            return Collections.emptyList();
        }
        final String group = normalized(groupIdentifier);
        final List<String> read = READ.get(group);
        if (read != null)
        {
            return read;
        }
        final GroupMessageTombstones.Rows rows = OwnSentLedger.ROWS;
        if (!rows.ready())
        {
            // Nothing to read, and nothing kept that would stand for the row once the database is open.
            return Collections.emptyList();
        }
        final List<String> stored = Collections.unmodifiableList(decode(rows.get(row)));
        final List<String> raced = READ.putIfAbsent(group, stored);
        return (raced != null) ? raced : stored;
    }

    /**
     * Whether {@code candidate} is one of the keys we have had in the group, the one we have now included: what a
     * receive path asks first, before it asks toxcore for our key now.
     */
    static boolean isOwnKey(final String groupIdentifier, final String candidate)
    {
        final String k = normalized(candidate);
        return (k != null) && keysOf(groupIdentifier).contains(k);
    }

    /** Whether {@code candidate} is a key we had in the group before the one we have now ({@link #isPrevious}). */
    static boolean isPreviousKey(final String groupIdentifier, final String currentKey, final String candidate)
    {
        return isPrevious(keysOf(groupIdentifier), currentKey, candidate);
    }

    /** The keys we had in the group before the one we have now, in lowercase ({@link #isPrevious}). */
    static Set<String> previousKeys(final String groupIdentifier, final String currentKey)
    {
        final List<String> keys = keysOf(groupIdentifier);
        final Set<String> previous = new HashSet<>();
        for (final String key : keys)
        {
            if (isPrevious(keys, currentKey, key))
            {
                previous.add(key);
            }
        }
        return previous;
    }

    /** Our key in the group now, noted on the writer thread (OwnSentLedger.later). */
    static void noteLater(final String groupIdentifier, final String key)
    {
        final String group = normalized(groupIdentifier);
        final String k = normalized(key);
        if (group == null || k == null)
        {
            return;
        }
        // Nothing to write when it is the newest already, which is every time but the first after a join.
        final List<String> known = READ.get(group);
        if (known != null && !known.isEmpty() && known.get(0).equals(k))
        {
            return;
        }
        OwnSentLedger.later(() -> note(group, k, true));
    }

    /**
     * On the writer thread: {@code key} among our keys in the group, as the newest ({@code newest}) or, for a key our
     * rows in the history name, as the oldest. The row is written only when the list changes. It is read anew, not
     * from what this run read: the list is written from this profile's row alone, whatever was read before a switch.
     * What it holds now is what this run reads from then on, also when nothing changed (a start): the member list
     * and the receive paths find it read, and the next note of the same key asks nothing of the writer.
     */
    static void note(final String groupIdentifier, final String key, final boolean newest)
    {
        final String row = rowKey(groupIdentifier);
        if (row == null || normalized(key) == null)
        {
            return;
        }
        final List<String> before = decode(OwnSentLedger.ROWS.get(row));
        final List<String> after = newest ? withNewest(before, key) : withOldest(before, key);
        if (!after.equals(before))
        {
            OwnSentLedger.ROWS.put(row, encode(after));
        }
        READ.put(normalized(groupIdentifier), Collections.unmodifiableList(after));
        // KHANDAQ (GRP-21, docs/DESIGN-group-member-proof.md section 7): a key of ours new in a group we had another
        // key in (we joined it again): the members we are linked with there hear a silent offer from it.
        if (newest && !before.isEmpty() && !before.get(0).equals(normalized(key)))
        {
            GroupContactExchange.ownKeyChangedLater(groupIdentifier, key);
        }
    }

    /** A new run, or another profile: the rows are read again. */
    static void forgetRead()
    {
        READ.clear();
    }
}
