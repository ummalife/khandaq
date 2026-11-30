package com.zoffcc.applications.trifa;

import android.util.Log;

import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.OrmaDatabase;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;

/**
 * KHANDAQ (inbox #74, spec D2): the ledger of the texts this profile sent in each group, to know our own old texts when
 * the members hand them back after a leave and a rejoin.
 *
 * <p>Every join gives us a new key in the group (OwnGroupKeys), and the history the members relay names our old texts
 * by the key we had. A key alone never makes a row ours (K-01): every member saw our old key, anybody can put it on a
 * relayed record, and nothing of the history sync is signed by its author. What we sent is proof only this phone has,
 * so a relayed text under one of our previous keys is ours when an entry here holds it ({@link #classify}), and nobody's
 * when none does.
 *
 * <p>An entry for every text that went to toxcore, once toxcore gave it its message id: one per part of a long text,
 * its bytes as they went, the reply header and the mention block included. It holds the group's chat id, the message
 * id, our key in the group then, the SHA-256 of the UTF-8 bytes and the time in seconds; never the text.
 *
 * <p>Bounds: the newest {@link #MAX_ENTRIES_PER_GROUP} entries of a group, in at most {@link #MAX_GROUPS} groups; a new
 * group past that drops the group written to least recently. g_opts rows only, one per entry and found by its key, as
 * NgcSignedHistory's verdicts are, and for the same reason (#244: no table of its own, no migration):
 * <ul>
 * <li>{@code kqownsent_<chat id>|<message id>}: {@code <seq>:<seconds>:<our key>:<sha256>}, the entry. A text that comes
 * back is looked up by this one row.</li>
 * <li>{@code kqownslot_<chat id>|<seq mod MAX_ENTRIES_PER_GROUP>}: {@code <seq>:<message id>}, the ring that says which
 * entry a new one pushes out.</li>
 * <li>{@code kqownmeta_<chat id>}: {@code <next seq>:<last written, seconds>}.</li>
 * <li>{@code kqowngroups}: the chat ids with entries, written only when a group comes or goes.</li>
 * </ul>
 * A text sent writes three small rows and, once the ring of its group is full, removes the entry it pushes out: no row
 * grows with the history, nothing is written over whole (spec D4). The writes run on a thread of their own
 * ({@link #later}), never on the UI thread. A leave and a chat deleted leave the rows (spec D3): they go only with the
 * profile.
 *
 * <p>The decisions are pure and unit-tested, the bounds of the rows too (OwnSentLedgerTest).
 */
final class OwnSentLedger
{
    private static final String TAG = "trifa.OwnSentLedger";

    static final int MAX_ENTRIES_PER_GROUP = 2000;
    static final int MAX_GROUPS = 300;

    static final String G_OPTS_ENTRY_PREFIX = "kqownsent_";
    static final String G_OPTS_SLOT_PREFIX = "kqownslot_";
    static final String G_OPTS_META_PREFIX = "kqownmeta_";
    static final String G_OPTS_GROUPS = "kqowngroups";
    /** Written once the keys and texts of the history were taken in (spec D1, D2: once, on the upgrade). */
    static final String G_OPTS_BACKFILLED = "kqownbackfill";

    private static final int MESSAGE_ID_HEX_LENGTH = 8;
    private static final int SHA256_HEX_LENGTH = 64;

    /** Where the rows are: the profile's g_opts; a test's own rows instead. */
    static volatile GroupMessageTombstones.Rows ROWS = HelperMessageDelete.G_OPTS_ROWS;

    enum Verdict
    {
        /** No relayed text under one of our previous keys: it goes the way any other does (spec B5, B6). */
        NOT_OURS,
        /** One of ours, as the ledger holds it (spec B2). */
        OURS,
        /** Under one of our previous keys, and the ledger does not hold it: an author not confirmed (spec B3). */
        UNPROVED
    }

    /** An entry as read from its row. */
    static final class Entry
    {
        final String groupIdentifier;
        final String messageId;
        final long seq;
        final long sentSeconds;
        final String authorKey;
        final String sha256Hex;

        Entry(final String groupIdentifier, final String messageId, final long seq, final long sentSeconds,
              final String authorKey, final String sha256Hex)
        {
            this.groupIdentifier = groupIdentifier;
            this.messageId = messageId;
            this.seq = seq;
            this.sentSeconds = sentSeconds;
            this.authorKey = authorKey;
            this.sha256Hex = sha256Hex;
        }
    }

    /** The number the next entry of a group takes, and when an entry of the group was written last (seconds). */
    static final class Meta
    {
        final long nextSeq;
        final long lastWriteSeconds;
        /** Whether the row is there: a group without one has used no slot (the row is written before the slot). */
        final boolean stored;

        Meta(final long nextSeq, final long lastWriteSeconds, final boolean stored)
        {
            this.nextSeq = nextSeq;
            this.lastWriteSeconds = lastWriteSeconds;
            this.stored = stored;
        }
    }

    /** A slot of the ring: the entry it holds. */
    static final class SlotRef
    {
        final long seq;
        final String messageId;

        SlotRef(final long seq, final String messageId)
        {
            this.seq = seq;
            this.messageId = messageId;
        }
    }

    private OwnSentLedger()
    {
    }

    // ---------------------------------------------------------------- pure decisions (unit-tested)

    /**
     * Spec B2 and B3. A text is ours when all four hold:
     * <ol>
     * <li>it was relayed to us ({@code relayed}): by the history sync or the relay, never as a member's live message;</li>
     * <li>its author key is one of our previous keys in the group ({@code previousOwnKey}, OwnGroupKeys);</li>
     * <li>the ledger holds this message id of this group under this very key ({@code entry});</li>
     * <li>the SHA-256 of its exact bytes is the one the ledger holds.</li>
     * </ol>
     * When the first two hold and either of the others does not, it is nobody's: never ours (K-01), never another
     * member's. When either of the first two does not hold, it is none of the ledger's business.
     *
     * @param entry the ledger's entry for this message id of this group ({@link #lookup}), null when there is none
     */
    static Verdict classify(final boolean relayed, final boolean previousOwnKey, final Entry entry,
                            final String groupIdentifier, final String messageId, final String authorKey,
                            final byte[] textUtf8)
    {
        if (!relayed || !previousOwnKey)
        {
            return Verdict.NOT_OURS;
        }
        if (entry == null || groupIdentifier == null || !groupIdentifier.trim().equalsIgnoreCase(entry.groupIdentifier)
            || messageId == null || !messageId.trim().equalsIgnoreCase(entry.messageId)
            || authorKey == null || !authorKey.trim().equalsIgnoreCase(entry.authorKey))
        {
            return Verdict.UNPROVED;
        }
        return coversText(entry, textUtf8) ? Verdict.OURS : Verdict.UNPROVED;
    }

    /** Whether the entry's hash is the SHA-256 of exactly these bytes. */
    static boolean coversText(final Entry entry, final byte[] textUtf8)
    {
        return entry != null && textUtf8 != null && entry.sha256Hex.equals(sha256Hex(textUtf8));
    }

    static String sha256Hex(final byte[] data)
    {
        return NgcHskStore.toHex(NgcHistSig.sha256Public(data));
    }

    /** A message id as stored: 8 hex characters in lowercase, or null. */
    static String normalizedMessageId(final String messageId)
    {
        if (messageId == null)
        {
            return null;
        }
        final String id = messageId.trim().toLowerCase(Locale.ROOT);
        return isHex(id, MESSAGE_ID_HEX_LENGTH) ? id : null;
    }

    /** What the row of an entry holds; null when any of it is not what an entry needs. */
    static String entryValue(final long seq, final long sentSeconds, final String authorKey, final String sha256Hex)
    {
        final String key = OwnGroupKeys.normalized(authorKey);
        if (seq < 0 || sentSeconds < 0 || key == null || !isLowerHex(sha256Hex, SHA256_HEX_LENGTH))
        {
            return null;
        }
        return seq + ":" + sentSeconds + ":" + key + ":" + sha256Hex;
    }

    /** The entry a row holds, or null: an entry never comes from a row that cannot be read whole. */
    static Entry decodeEntry(final String groupIdentifier, final String messageId, final String stored)
    {
        final String group = OwnGroupKeys.normalized(groupIdentifier);
        final String id = normalizedMessageId(messageId);
        if (stored == null || group == null || id == null)
        {
            return null;
        }
        final String[] parts = stored.split(":", -1);
        if (parts.length != 4)
        {
            return null;
        }
        final long seq = number(parts[0]);
        final long sentSeconds = number(parts[1]);
        final String key = OwnGroupKeys.normalized(parts[2]);
        if (seq < 0 || sentSeconds < 0 || key == null || !key.equals(parts[2])
            || !isLowerHex(parts[3], SHA256_HEX_LENGTH))
        {
            return null;
        }
        return new Entry(group, id, seq, sentSeconds, key, parts[3]);
    }

    /** The slot of the ring an entry takes: the one the entry {@link #MAX_ENTRIES_PER_GROUP} before it took. */
    static int slotOf(final long seq)
    {
        return (int) Math.floorMod(seq, (long) MAX_ENTRIES_PER_GROUP);
    }

    static String slotValue(final long seq, final String messageId)
    {
        return seq + ":" + messageId;
    }

    static SlotRef decodeSlot(final String stored)
    {
        if (stored == null)
        {
            return null;
        }
        final int colon = stored.indexOf(':');
        if (colon < 0)
        {
            return null;
        }
        final long seq = number(stored.substring(0, colon));
        final String id = normalizedMessageId(stored.substring(colon + 1));
        return (seq < 0 || id == null) ? null : new SlotRef(seq, id);
    }

    static String metaValue(final Meta meta)
    {
        return meta.nextSeq + ":" + meta.lastWriteSeconds;
    }

    /** The meta row read back; one that is none reads as no row, and the ring starts over its slots. */
    static Meta decodeMeta(final String stored)
    {
        if (stored != null)
        {
            final int colon = stored.indexOf(':');
            if (colon > 0)
            {
                final long next = number(stored.substring(0, colon));
                final long last = number(stored.substring(colon + 1));
                if (next >= 0 && last >= 0)
                {
                    return new Meta(next, last, true);
                }
            }
        }
        return new Meta(0L, 0L, false);
    }

    static List<String> decodeGroups(final String stored)
    {
        final List<String> groups = new ArrayList<>();
        if (stored == null || stored.isEmpty())
        {
            return groups;
        }
        for (final String part : stored.split(","))
        {
            final String group = OwnGroupKeys.normalized(part);
            if (group != null && !groups.contains(group))
            {
                groups.add(group);
            }
        }
        return groups;
    }

    static String encodeGroups(final Collection<String> groups)
    {
        return String.join(",", groups);
    }

    /**
     * The group to drop when a new one comes and {@link #MAX_GROUPS} have entries: the one written to least recently,
     * of two written in the same second the one whose chat id sorts first. Null for none.
     */
    static String leastRecentlyWritten(final Map<String, Long> lastWriteSecondsByGroup)
    {
        String oldest = null;
        long oldestAt = Long.MAX_VALUE;
        for (final Map.Entry<String, Long> group : lastWriteSecondsByGroup.entrySet())
        {
            final long at = (group.getValue() == null) ? 0L : group.getValue();
            if ((oldest == null) || (at < oldestAt) || ((at == oldestAt) && (group.getKey().compareTo(oldest) < 0)))
            {
                oldest = group.getKey();
                oldestAt = at;
            }
        }
        return oldest;
    }

    private static boolean isHex(final String s, final int length)
    {
        if (s == null || s.length() != length)
        {
            return false;
        }
        for (int i = 0; i < s.length(); i++)
        {
            if (Character.digit(s.charAt(i), 16) < 0)
            {
                return false;
            }
        }
        return true;
    }

    private static boolean isLowerHex(final String s, final int length)
    {
        return isHex(s, length) && s.equals(s.toLowerCase(Locale.ROOT));
    }

    /** A decimal number of digits only, or -1. */
    private static long number(final String s)
    {
        if (s == null || s.isEmpty() || s.length() > 18)
        {
            return -1L;
        }
        for (int i = 0; i < s.length(); i++)
        {
            if (s.charAt(i) < '0' || s.charAt(i) > '9')
            {
                return -1L;
            }
        }
        return Long.parseLong(s);
    }

    // ---------------------------------------------------------------- the rows

    static String entryRow(final String group, final String messageId)
    {
        return G_OPTS_ENTRY_PREFIX + group + "|" + messageId;
    }

    static String slotRow(final String group, final int slot)
    {
        return G_OPTS_SLOT_PREFIX + group + "|" + slot;
    }

    static String metaRow(final String group)
    {
        return G_OPTS_META_PREFIX + group;
    }

    /** All the writer's state is read and changed under it, on the writer thread. */
    private static final Object LOCK = new Object();
    /** The meta rows as read or written this run, by chat id. */
    private static final Map<String, Meta> METAS = new HashMap<>();
    /** The chat ids with entries as read or written this run; null until read. */
    private static List<String> groupsWithEntries = null;

    /** The thread the rows are written on: one, so that they are written in the order asked. A test runs them inline. */
    static volatile Executor writer = Executors.newSingleThreadExecutor(runnable ->
    {
        final Thread thread = new Thread(runnable, "own-sent-ledger");
        thread.setDaemon(true);
        return thread;
    });

    /**
     * Runs {@code task} on the writer thread, for the profile whose database is open now: when another is open by
     * then, or none, it does not run. A failure is logged, never thrown at the caller: the ledger only ever adds proof.
     */
    static void later(final Runnable task)
    {
        final GroupMessageTombstones.Rows rows = ROWS;
        if (!rows.ready())
        {
            return;
        }
        final OrmaDatabase profile = TrifaToxService.orma;
        try
        {
            writer.execute(() ->
            {
                synchronized (LOCK)
                {
                    if (TrifaToxService.orma != profile || ROWS != rows || !rows.ready())
                    {
                        return;
                    }
                    try
                    {
                        task.run();
                    }
                    catch (Throwable t)
                    {
                        Log.w(TAG, "later:EE:" + t.getClass().getSimpleName() + ":" + t.getMessage());
                    }
                }
            });
        }
        catch (RejectedExecutionException ignored)
        {
        }
    }

    /** A text toxcore took, with the message id it gave it: into the ledger, on the writer thread. */
    static void recordLater(final String groupIdentifier, final String messageId, final String authorKey,
                            final byte[] textUtf8, final long sentSeconds)
    {
        later(() -> record(groupIdentifier, messageId, authorKey, textUtf8, sentSeconds));
    }

    /**
     * On the writer thread: the entry for this text. The meta row first, so that a stop right after it leaves a slot
     * unused, never one used twice; the entry the new one pushes out of the ring goes before its slot is taken.
     */
    static void record(final String groupIdentifier, final String messageId, final String authorKey,
                       final byte[] textUtf8, final long sentSeconds)
    {
        final String group = OwnGroupKeys.normalized(groupIdentifier);
        final String id = normalizedMessageId(messageId);
        final String hash = (textUtf8 == null) ? null : sha256Hex(textUtf8);
        if (group == null || id == null || entryValue(0L, sentSeconds, authorKey, hash) == null)
        {
            return;
        }
        final GroupMessageTombstones.Rows rows = ROWS;
        keepGroup(rows, group);
        final Meta meta = metaOf(rows, group);
        final long seq = meta.nextSeq;
        writeMeta(rows, group, new Meta(seq + 1L, Math.max(meta.lastWriteSeconds, sentSeconds), true));
        final String slot = slotRow(group, slotOf(seq));
        final SlotRef pushedOut = decodeSlot(rows.get(slot));
        if (pushedOut != null)
        {
            removeEntry(rows, group, pushedOut);
        }
        rows.put(slot, slotValue(seq, id));
        rows.put(entryRow(group, id), entryValue(seq, sentSeconds, authorKey, hash));
    }

    /** The ledger's entry for this message id of this group, or null: one row, found by its key; any thread. */
    static Entry lookup(final String groupIdentifier, final String messageId)
    {
        final String group = OwnGroupKeys.normalized(groupIdentifier);
        final String id = normalizedMessageId(messageId);
        final GroupMessageTombstones.Rows rows = ROWS;
        if (group == null || id == null || !rows.ready())
        {
            return null;
        }
        return decodeEntry(group, id, rows.get(entryRow(group, id)));
    }

    /**
     * The entry a slot held, unless its message id was written again since: the entry is then the later one's, which
     * a later slot holds. A row that is no entry goes too.
     */
    private static void removeEntry(final GroupMessageTombstones.Rows rows, final String group, final SlotRef ref)
    {
        final String row = entryRow(group, ref.messageId);
        final String stored = rows.get(row);
        if (stored == null)
        {
            return;
        }
        final Entry entry = decodeEntry(group, ref.messageId, stored);
        if (entry == null || entry.seq == ref.seq)
        {
            rows.remove(row);
        }
    }

    private static Meta metaOf(final GroupMessageTombstones.Rows rows, final String group)
    {
        Meta meta = METAS.get(group);
        if (meta == null)
        {
            meta = decodeMeta(rows.get(metaRow(group)));
            METAS.put(group, meta);
        }
        return meta;
    }

    private static void writeMeta(final GroupMessageTombstones.Rows rows, final String group, final Meta meta)
    {
        rows.put(metaRow(group), metaValue(meta));
        METAS.put(group, meta);
    }

    /** The group among those with entries; a new one past the bound drops the one written to least recently. */
    private static void keepGroup(final GroupMessageTombstones.Rows rows, final String group)
    {
        if (groupsWithEntries == null)
        {
            groupsWithEntries = Collections.unmodifiableList(decodeGroups(rows.get(G_OPTS_GROUPS)));
        }
        if (groupsWithEntries.contains(group))
        {
            return;
        }
        final List<String> next = new ArrayList<>(groupsWithEntries);
        while (next.size() >= MAX_GROUPS)
        {
            final Map<String, Long> lastWrites = new HashMap<>();
            for (final String g : next)
            {
                lastWrites.put(g, metaOf(rows, g).lastWriteSeconds);
            }
            final String dropped = leastRecentlyWritten(lastWrites);
            dropGroup(rows, dropped);
            next.remove(dropped);
        }
        next.add(group);
        rows.put(G_OPTS_GROUPS, encodeGroups(next));
        groupsWithEntries = Collections.unmodifiableList(next);
    }

    /** Every entry and slot of the group, then its meta row: a stop midway has the group dropped again. */
    private static void dropGroup(final GroupMessageTombstones.Rows rows, final String group)
    {
        final Meta meta = metaOf(rows, group);
        final long used = meta.stored ? Math.min(meta.nextSeq, (long) MAX_ENTRIES_PER_GROUP) : MAX_ENTRIES_PER_GROUP;
        for (int slot = 0; slot < used; slot++)
        {
            final String row = slotRow(group, slot);
            final String stored = rows.get(row);
            if (stored == null)
            {
                continue;
            }
            final SlotRef ref = decodeSlot(stored);
            if (ref != null)
            {
                removeEntry(rows, group, ref);
            }
            rows.remove(row);
        }
        rows.remove(metaRow(group));
        METAS.remove(group);
        HelperGeneric.logI(TAG, "dropGroup:the group written to least recently made room");
    }

    // ---------------------------------------------------------------- once: what the history keeps

    /**
     * Spec D1 and D2, once per profile: our keys and texts in the history this phone keeps, for what was sent before
     * this build kept a ledger. A group at a time, each a task of its own, so that a profile switched meanwhile stops
     * it; the row that says it is done goes last, so a stop has it start over, and what is in the ledger by then stays.
     */
    static void backfillLater()
    {
        later(() ->
        {
            if ("1".equals(ROWS.get(G_OPTS_BACKFILLED)))
            {
                return;
            }
            for (final GroupDB group : TrifaToxService.orma.selectFromGroupDB().toList())
            {
                final String id = (group == null) ? null : OwnGroupKeys.normalized(group.group_identifier);
                if (id != null)
                {
                    later(() -> backfill(id));
                }
            }
            later(() -> ROWS.put(G_OPTS_BACKFILLED, "1"));
        });
    }

    /**
     * On the writer thread: one group's keys and texts in the history. The keys of our own rows, texts and files
     * alike, as the oldest (OwnGroupKeys.withOldest); the newest {@link #MAX_ENTRIES_PER_GROUP} of our texts that went
     * (a message id and words), the oldest first, so that the ring keeps the newest. A private message is no text of
     * the group's history.
     */
    static void backfill(final String groupIdentifier)
    {
        final String group = OwnGroupKeys.normalized(groupIdentifier);
        final OrmaDatabase db = TrifaToxService.orma;
        if (group == null || db == null)
        {
            return;
        }
        for (final String key : ownKeysInHistory(db, group))
        {
            OwnGroupKeys.note(group, key, false);
        }
        final List<GroupMessage> texts = db.selectFromGroupMessage().
                group_identifierEq(group).
                directionEq(1).
                TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_TYPE_TEXT.value).
                message_id_toxNotEq(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX).
                orderBySent_timestampDesc().
                limit(MAX_ENTRIES_PER_GROUP).
                toList();
        for (int i = texts.size() - 1; i >= 0; i--)
        {
            final GroupMessage m = texts.get(i);
            if (m == null || m.private_message != 0 || m.text == null || m.text.isEmpty()
                || (m.sent_privately_to_tox_group_peer_pubkey != null
                    && !m.sent_privately_to_tox_group_peer_pubkey.isEmpty()))
            {
                continue;
            }
            final String id = normalizedMessageId(m.message_id_tox);
            if (id == null || lookup(group, id) != null)
            {
                continue;
            }
            record(group, id, m.tox_group_peer_pubkey, m.text.getBytes(StandardCharsets.UTF_8),
                   Math.max(0L, m.sent_timestamp) / 1000L);
        }
    }

    /**
     * The keys of our own rows of the group, the newest first. Each query asks for the newest of our rows under a key
     * not found yet: as many queries as keys, and no more than the cap takes.
     */
    private static List<String> ownKeysInHistory(final OrmaDatabase db, final String group)
    {
        final List<String> keys = new ArrayList<>();
        // As stored, whatever their case: a key is left out of the next query by the very text of its rows.
        final List<String> asStored = new ArrayList<>();
        for (int round = 0; (round < OwnGroupKeys.MAX_KEYS_PER_GROUP * 2)
                            && (keys.size() < OwnGroupKeys.MAX_KEYS_PER_GROUP); round++)
        {
            GroupMessage query = db.selectFromGroupMessage().
                    group_identifierEq(group).
                    directionEq(1).
                    tox_group_peer_pubkeyIsNotNull();
            for (final String stored : asStored)
            {
                query = query.tox_group_peer_pubkeyNotEq(stored);
            }
            final List<GroupMessage> newest = query.orderByIdDesc().limit(1).toList();
            if (newest == null || newest.isEmpty())
            {
                break;
            }
            final String stored = newest.get(0).tox_group_peer_pubkey;
            asStored.add(stored);
            final String key = OwnGroupKeys.normalized(stored);
            if (key != null && !keys.contains(key))
            {
                keys.add(key);
            }
        }
        return keys;
    }

    /**
     * A new run, or another profile: the rows are read again. The writer's own state goes on the writer thread, after
     * what was asked of it before (which another profile's database no longer takes, {@link #later}).
     */
    static void forgetRead()
    {
        OwnGroupKeys.forgetRead();
        try
        {
            writer.execute(() ->
            {
                synchronized (LOCK)
                {
                    METAS.clear();
                    groupsWithEntries = null;
                    OwnGroupKeys.forgetRead();
                }
            });
        }
        catch (RejectedExecutionException ignored)
        {
        }
    }
}
