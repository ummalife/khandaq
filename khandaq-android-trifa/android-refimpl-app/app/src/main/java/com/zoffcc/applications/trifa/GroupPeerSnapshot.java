package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;

import com.zoffcc.applications.sorm.GroupPeerDB;
import com.zoffcc.applications.sorm.OrmaDatabase;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * KHANDAQ (ANR, 16.12.2026): the rows of a group's members (GroupPeerDB), read once by the load of the group's log on
 * its worker (keep, in GroupMessageListFragment.read_log). The binding of the log asked the table on the main thread
 * for the name of an author toxcore does not list (HelperGroup.group_peer_name_from_records: up to three queries) and
 * for the author of every quoted reply (HelperReply.memberKeyByTail: up to three LIKE queries); with the snapshot of
 * the group it takes the same answers from here. A write of a member's name or of who the members are ends the
 * snapshot (changed, renamed); so does another profile's database. With none, the table is asked as before.
 */
final class GroupPeerSnapshot
{
    /** The snapshot of the group whose log was loaded last; one at a time. */
    @Nullable
    private static volatile GroupPeerSnapshot kept = null;
    /** Bumped by every write of a member's name or of the members of a group. */
    private static final AtomicLong WRITES = new AtomicLong();
    /** The answer of keyOfTail for none or for two members. */
    private static final String NONE = "";

    private final OrmaDatabase of;
    private final long writes;
    /** The rows of each spelling of the group's id (as given, small, capital), in the order the table gave them. */
    private final Map<String, List<GroupPeerDB>> rowsById;
    /** The first row of each key as stored, by the group's id as stored. */
    private final Map<String, Map<String, GroupPeerDB>> rowByKey = new HashMap<>();
    /** The answers of keyOfTail so far, by the group's id and the tail asked. */
    private final ConcurrentHashMap<String, String> keysByTail = new ConcurrentHashMap<>();

    private GroupPeerSnapshot(final OrmaDatabase of, final long writes, final Map<String, List<GroupPeerDB>> rowsById)
    {
        this.of = of;
        this.writes = writes;
        this.rowsById = rowsById;
        for (final Map.Entry<String, List<GroupPeerDB>> rows : rowsById.entrySet())
        {
            final Map<String, GroupPeerDB> byKey = new HashMap<>();
            for (final GroupPeerDB row : rows.getValue())
            {
                byKey.putIfAbsent(row.tox_group_peer_pubkey, row);
            }
            rowByKey.put(rows.getKey(), byKey);
        }
    }

    /** A member's name or the members of a group were written: the snapshot is old now. */
    static void changed()
    {
        WRITES.incrementAndGet();
    }

    /** A member's row was written with the name now over the name was: the snapshot is old if they differ. */
    static void renamed(@Nullable final String was, @Nullable final String now)
    {
        if (!Objects.equals(was, now))
        {
            changed();
        }
    }

    /**
     * The rows of the group's members read from the table, unless its snapshot is still good. On the worker of the
     * load of the group's log, never on the main thread.
     */
    static void keep(@Nullable final String groupIdentifier)
    {
        final OrmaDatabase db = TrifaToxService.orma;
        if ((db == null) || (groupIdentifier == null) || (of(groupIdentifier) != null))
        {
            return;
        }
        final long writesBefore = WRITES.get();
        final Map<String, List<GroupPeerDB>> rowsById = new HashMap<>();
        try
        {
            for (final String id : spellings(groupIdentifier))
            {
                final List<GroupPeerDB> rows = new ArrayList<>();
                final List<GroupPeerDB> found = db.selectFromGroupPeerDB().group_identifierEq(id).toList();
                if (found != null)
                {
                    for (final GroupPeerDB row : found)
                    {
                        if ((row != null) && (row.tox_group_peer_pubkey != null))
                        {
                            rows.add(row);
                        }
                    }
                }
                rowsById.put(id, Collections.unmodifiableList(rows));
            }
        }
        catch (Exception e)
        {
            return;
        }
        kept = new GroupPeerSnapshot(db, writesBefore, rowsById);
    }

    /**
     * The snapshot that holds the rows of this spelling of the group's id, while nothing was written since it was
     * read, of the profile open now; else null.
     */
    @Nullable
    static GroupPeerSnapshot of(@Nullable final String groupIdentifier)
    {
        final GroupPeerSnapshot s = kept;
        return ((s != null) && (groupIdentifier != null) && s.rowsById.containsKey(groupIdentifier)
                && (s.of == TrifaToxService.orma) && (s.writes == WRITES.get())) ? s : null;
    }

    /**
     * As HelperGroup.lookup_group_peer_by_pubkey: the row of the member by the group's id as given and the key as
     * given, in capitals or in small letters; null for none.
     */
    @Nullable
    GroupPeerDB row(final String groupIdentifier, @Nullable final String key)
    {
        final Map<String, GroupPeerDB> byKey = rowByKey.get(groupIdentifier);
        if ((byKey == null) || (key == null) || key.trim().isEmpty())
        {
            return null;
        }
        final String trimmed = key.trim();
        for (final String spelled : new String[]{trimmed, trimmed.toUpperCase(Locale.ROOT),
                                                 trimmed.toLowerCase(Locale.ROOT)})
        {
            final GroupPeerDB row = byKey.get(spelled);
            if (row != null)
            {
                return row;
            }
        }
        return null;
    }

    /**
     * As HelperReply.memberKeyByTail: the key, as a row keeps it, of the one member whose key ends in tail, by the
     * group's id in each spelling; null for none or for two.
     */
    @Nullable
    String keyOfTail(final String groupIdentifier, final String tail)
    {
        final String asked = groupIdentifier + "/" + tail;
        final String known = keysByTail.get(asked);
        if (known != null)
        {
            return known.isEmpty() ? null : known;
        }
        String found = null;
        boolean two = false;
        for (final String id : spellings(groupIdentifier))
        {
            final List<GroupPeerDB> rows = rowsById.get(id);
            for (final GroupPeerDB row : (rows == null) ? Collections.<GroupPeerDB>emptyList() : rows)
            {
                if (!two && HelperReply.tailOf(row.tox_group_peer_pubkey, tail))
                {
                    two = (found != null) && !found.equalsIgnoreCase(row.tox_group_peer_pubkey);
                    found = row.tox_group_peer_pubkey;
                }
            }
        }
        final String answer = two ? null : found;
        keysByTail.put(asked, (answer == null) ? NONE : answer);
        return answer;
    }

    /** The group's id in the spellings its rows may keep: as given, in small letters, in capitals. */
    static Set<String> spellings(final String groupIdentifier)
    {
        return new LinkedHashSet<>(Arrays.asList(groupIdentifier, groupIdentifier.toLowerCase(Locale.ROOT),
                                                 groupIdentifier.toUpperCase(Locale.ROOT)));
    }
}
