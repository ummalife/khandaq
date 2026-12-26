package com.zoffcc.applications.trifa;

import android.os.SystemClock;
import android.util.Log;

import com.zoffcc.applications.sorm.GroupMessage;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import androidx.annotation.Nullable;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.5): the map of a whole as a member serves it with the history of a
 * group, the private packet {@code 02 6E}: the map its author sent the group (7.3, GroupWholeMap), the author's key in
 * the group and the message id of each part, in their order. So the parts of a whole whose map did not come live are
 * put together by the next serve of the history that has it.
 *
 * <pre>map(106 + 2N) | author_pub(32) | N x message id(4)</pre>
 *
 * 138 + 6N bytes. A member drops one whose map is to be dropped by 7.3 rule 1, whose author's history-signing key it
 * does not know, or whose signature does not verify (GroupWholeMap.admitsRelayed): who served it says nothing of who
 * wrote it. It keeps the others in memory alone, at most MAPS_PER_GROUP for a group, a new one pushing out the one that
 * came first, each for MAP_WAIT_MS, until it holds a text of that author to the group under each of its ids
 * (Rows.under). It looks for them when the map comes and when a row of the history of that author under one of its ids
 * comes, stored or found here already (MainActivity, after HelperGroup.handle_incoming_sync_group_message); a live text
 * that comes after the map does not make it look. Once it holds them all, the map is done: those texts are a whole,
 * bound as a live one (GroupWholeBook.theirs), when each is of no whole yet and taken by no map of the group that waits
 * (GroupWholeReceive.holds), they open with one block of a topic or with none, and their lengths and the SHA-256 of
 * them put together, without their blocks, are the map's. A whole made so notifies nothing.
 *
 * <p>tools/long-texts/build_long_text_vectors.py (relayed_map, read_relayed, Receiver.on_relayed, on_history and
 * try_relayed) is the same; LongTextVectorsTest holds the two together (relayedWrites, relayedReads, wholeRuns h01 to
 * h08). A serve sends the map of a whole once, right before the first of its parts that goes (Serve).
 */
final class GroupWholeRelayed
{
    private static final String TAG = "trifa.GroupWholeRelayed";
    /** As many maps of the history for a group as of the live path (7.4), each kept as long. */
    static final int MAPS_PER_GROUP = GroupWholeReceiver.MAPS_PER_GROUP;
    static final long MAP_WAIT_MS = GroupWholeReceiver.MAP_WAIT_MS;
    private static final int KEY_SIZE = 32;
    private static final int ID_SIZE = 4;
    /** Where a row of the history (01 02) says the message id of its text, and its author's key right after. */
    private static final int ROW_ID_AT = NgcHistSigParser.HEADER_SIZE;
    private static final int ROW_AUTHOR_AT = ROW_ID_AT + ID_SIZE;

    /** What a member takes of a map of the history: the author's map as it came, what it says, its author, the ids. */
    static final class Read
    {
        /** The author's map as it came, its first 106 + 2N bytes. */
        final byte[] map;
        final GroupWholeMap.Read says;
        /** The author's key in the group, in capitals as toxcore gives the keys. */
        final String author;
        /** The message id of each part, in their order, in lower case as the rows keep them. */
        final String[] ids;

        Read(final byte[] map, final GroupWholeMap.Read says, final String author, final String[] ids)
        {
            this.map = map;
            this.says = says;
            this.author = author;
            this.ids = ids;
        }
    }

    /** A text of the group as the rows say it: its row, its words as stored, and whether it may be a part. */
    static final class Row
    {
        final long id;
        @Nullable
        final String words;
        /** Of no whole yet, and taken by no map of the group that waits. */
        final boolean free;

        Row(final long id, @Nullable final String words, final boolean free)
        {
            this.id = id;
            this.words = words;
            this.free = free;
        }
    }

    /** The rows of the app; a test puts its own (useForTest). */
    interface Rows
    {
        /** The first text of author to the group under the message id, or null: a file or a private message is none. */
        @Nullable
        Row under(String groupId, String author, String id);

        /** The rows of a whole of author, in the order of its parts, bound as one; false when they are not. */
        boolean bind(String groupId, String author, long[] rows, String words, byte[] map);
    }

    static final Rows APP = new Rows()
    {
        @Override
        public Row under(final String groupId, final String author, final String id)
        {
            if (TrifaToxService.orma == null)
            {
                return null;
            }
            // By the index of the message ids, as the dedup of the history looks a text up (HelperGroup).
            for (final GroupMessage m : TrifaToxService.orma.selectFromGroupMessage().group_identifierWithIdEq(groupId)
                                                            .tox_group_peer_pubkeyWithIdEq(author).message_id_toxEq(id)
                                                            .orderByIdAsc().toList())
            {
                if (m.private_message == 0 && m.TRIFA_MESSAGE_TYPE == TRIFA_MSG_TYPE_TEXT.value)
                {
                    return new Row(m.id, m.text, m.whole_first == 0L && !GroupWholeReceive.holds(m.id));
                }
            }
            return null;
        }

        @Override
        public boolean bind(final String groupId, final String author, final long[] rows, final String words,
                            final byte[] map)
        {
            return GroupWholeBook.theirs(groupId, author, rows, words, map);
        }
    };

    /** A map kept: what it says, and when it came. */
    private static final class Kept
    {
        final Read read;
        final long at;

        Kept(final Read read, final long at)
        {
            this.read = read;
            this.at = at;
        }
    }

    private static final Object LOCK = new Object();
    /** The maps kept of each group, in the order they came, by the group's id in lower case. */
    private static final Map<String, List<Kept>> KEPT = new HashMap<>();
    private static Rows rows = APP;

    private GroupWholeRelayed()
    {
    }

    /** A test's rows, or the app's again with null: no map kept either way. */
    static void useForTest(@Nullable final Rows testRows)
    {
        synchronized (LOCK)
        {
            rows = (testRows != null) ? testRows : APP;
            KEPT.clear();
        }
    }

    /**
     * The map of the history of a whole, as a serve sends it: its author's map as it came, the author's key and the
     * message id of each part, in their order. Null when the map is to be dropped by 7.3 rule 1, when the key is not 32
     * bytes of hex, or when there is not one id of 4 bytes of hex for each part.
     */
    @Nullable
    static byte[] packet(@Nullable final byte[] map, @Nullable final String author, @Nullable final List<String> ids)
    {
        final GroupWholeMap.Read says = (map == null) ? null : GroupWholeMap.read(map, map.length);
        final byte[] key = NgcHskStore.fromHex(author);
        if (says == null || key == null || key.length != KEY_SIZE || ids == null || ids.size() != says.lengths.length)
        {
            return null;
        }
        final ByteBuffer b = ByteBuffer.allocate(map.length + KEY_SIZE + ID_SIZE * ids.size()).put(map).put(key);
        for (final String id : ids)
        {
            final byte[] bytes = NgcHskStore.fromHex(id);
            if (bytes == null || bytes.length != ID_SIZE)
            {
                return null;
            }
            b.put(bytes);
        }
        return b.array();
    }

    /**
     * The maps of one serve of the history to one member (docs/LONG-TEXTS.md 7.5): the 130 minutes and their long part
     * are one serve (docs/NETWORK.md C6 rule 36), a new member's session another (NewMemberHistoryServer). Right before
     * a row goes, before all that goes with it, the map of its whole goes when the row is a part of one whose map this
     * serve did not try yet and every part is here under its id; each whole is tried once a serve, taken or refused.
     */
    static final class Serve
    {
        /** How the serve sends a map to its member: true when toxcore took it. */
        interface Sender
        {
            boolean send(byte[] packet);
        }

        @Nullable
        private final String groupId;
        private final Sender sender;
        /** The wholes whose map this serve tried, by the row of their first part. */
        private final Set<Long> tried = new HashSet<>();

        Serve(@Nullable final String groupId, final Sender sender)
        {
            this.groupId = groupId;
            this.sender = sender;
        }

        /** Right before row goes: the map of its whole, when there is one to go. False only when toxcore refused it. */
        boolean before(@Nullable final GroupMessage row)
        {
            if (row == null || row.whole_first <= 0L || !tried.add(row.whole_first))
            {
                return true;
            }
            final byte[] packet = served(groupId, row.whole_first);
            return packet == null || sender.send(packet);
        }
    }

    /**
     * The map of the history of the whole whose first part's row is first, as a serve sends it (packet), or null: the
     * book keeps no map of it, or not every part is here, under its id, as a row of the group of one author and no
     * private message; a part of ours that waits as the rest of its whole has no id yet (7.1). The parts are read by
     * the index of the group's rows, each row of the group looked at for its whole: one read for a whole a serve, and
     * none where the book keeps no map.
     */
    @Nullable
    static byte[] served(@Nullable final String groupId, final long first)
    {
        if (groupId == null || first <= 0L || TrifaToxService.orma == null)
        {
            return null;
        }
        final GroupWholeBook.Entry entry = GroupWholeBook.of(first);
        if (entry == null)
        {
            return null;
        }
        final List<GroupMessage> found;
        try
        {
            found = TrifaToxService.orma.selectFromGroupMessage().group_identifierEq(groupId.toLowerCase(Locale.ROOT))
                                        .whole_firstEq(first).toList();
        }
        catch (Exception e)
        {
            Log.i(TAG, "served:EE:" + e.getMessage());
            return null;
        }
        // sorm gives null when it could not bind the values.
        if (found == null || found.isEmpty())
        {
            return null;
        }
        final List<GroupMessage> parts = new ArrayList<>(found);
        // A part stored before the first, as a long part brings them, is in its place all the same.
        Collections.sort(parts, (x, y) -> Integer.compare(x.whole_index, y.whole_index));
        final String author = parts.get(0).tox_group_peer_pubkey;
        final List<String> ids = new ArrayList<>(parts.size());
        for (final GroupMessage m : parts)
        {
            if (m.private_message != 0 || author == null || !author.equalsIgnoreCase(m.tox_group_peer_pubkey)
                || HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX.equals(m.message_id_tox))
            {
                return null;
            }
            ids.add(m.message_id_tox);
        }
        return packet(entry.map, author, ids);
    }

    /**
     * A map of the history as a member takes it, the first length bytes of data, or null to drop it: its map is to be
     * dropped by 7.3 rule 1, or what follows it is not the author's key and one id for each part, no fewer bytes and
     * no more.
     */
    @Nullable
    static Read read(@Nullable final byte[] data, final int length)
    {
        if (data == null || length < NgcHistSigParser.HEADER_SIZE + 2 || length > data.length)
        {
            return null;
        }
        final int count = data[NgcHistSigParser.HEADER_SIZE + 1] & 0xFF;
        final int size = GroupWholeMap.length(count);
        if (length != size + KEY_SIZE + ID_SIZE * count)
        {
            return null;
        }
        final GroupWholeMap.Read says = GroupWholeMap.read(data, size);
        if (says == null)
        {
            return null;
        }
        final String[] ids = new String[count];
        for (int i = 0; i < count; i++)
        {
            final int at = size + KEY_SIZE + ID_SIZE * i;
            ids[i] = NgcHskStore.toHex(Arrays.copyOfRange(data, at, at + ID_SIZE));
        }
        return new Read(Arrays.copyOf(data, size), says,
                        NgcHskStore.toHex(Arrays.copyOfRange(data, size, size + KEY_SIZE)).toUpperCase(Locale.ROOT),
                        ids);
    }

    /** The private packet callback of a group (MainActivity): a map of the history, from the member that serves it. */
    static void onPacket(final long groupNumber, final long peerId, final byte[] data, final long length)
    {
        try
        {
            relayed(HelperGroup.tox_group_by_groupnum__wrapper(groupNumber), data, length,
                    SystemClock.elapsedRealtime());
        }
        catch (Exception e)
        {
            Log.i(TAG, "onPacket:EE:" + e.getMessage());
        }
    }

    /**
     * A map of the history of the group, the first length bytes of data, that came at now: dropped when read drops it
     * or GroupWholeMap does not admit it; kept otherwise, the first kept of the group pushed out when it keeps 64, and
     * it looks for its texts at once.
     */
    static void relayed(@Nullable final String groupId, @Nullable final byte[] data, final long length, final long now)
    {
        if (groupId == null || data == null || length < 0 || length > data.length)
        {
            return;
        }
        final Read read = read(data, (int) length);
        if (read == null || !GroupWholeMap.admitsRelayed(groupId, read.author, read.says))
        {
            return;
        }
        final String group = groupId.toLowerCase(Locale.ROOT);
        synchronized (LOCK)
        {
            sweep(now);
            List<Kept> kept = KEPT.get(group);
            if (kept == null)
            {
                kept = new ArrayList<>();
                KEPT.put(group, kept);
            }
            if (kept.size() >= MAPS_PER_GROUP)
            {
                kept.remove(0);
            }
            final Kept k = new Kept(read, now);
            kept.add(k);
            look(group, kept, k);
            if (kept.isEmpty())
            {
                KEPT.remove(group);
            }
        }
    }

    /** A row of the history, its packet 01 02, once the receive path handled it (MainActivity). */
    static void onHistoryRow(final long groupNumber, final byte[] data, final long length)
    {
        try
        {
            historyRow(HelperGroup.tox_group_by_groupnum__wrapper(groupNumber), data, length,
                       SystemClock.elapsedRealtime());
        }
        catch (Exception e)
        {
            Log.i(TAG, "onHistoryRow:EE:" + e.getMessage());
        }
    }

    /**
     * A row of the history of the group that came at now, the first length bytes of data, read as the receive path
     * reads it (HelperGroup.handle_incoming_sync_group_message): the message id of its text at 8, its author's key at
     * 12. A packet too short for both says nothing.
     */
    static void historyRow(@Nullable final String groupId, @Nullable final byte[] data, final long length,
                           final long now)
    {
        if (data == null || length < ROW_AUTHOR_AT + KEY_SIZE || length > data.length)
        {
            return;
        }
        history(groupId, NgcHskStore.toHex(Arrays.copyOfRange(data, ROW_AUTHOR_AT, ROW_AUTHOR_AT + KEY_SIZE)),
                NgcHskStore.toHex(Arrays.copyOfRange(data, ROW_ID_AT, ROW_ID_AT + ID_SIZE)), now);
    }

    /**
     * A row of the history of the group came at now: a text of author under the message id, stored or found here
     * already. Each map kept of that author that names the id looks for its texts; no other does.
     */
    static void history(@Nullable final String groupId, @Nullable final String author, @Nullable final String id,
                        final long now)
    {
        if (groupId == null || author == null || id == null)
        {
            return;
        }
        final String group = groupId.toLowerCase(Locale.ROOT);
        final String member = author.toUpperCase(Locale.ROOT);
        final String messageId = id.toLowerCase(Locale.ROOT);
        synchronized (LOCK)
        {
            sweep(now);
            final List<Kept> kept = KEPT.get(group);
            if (kept == null)
            {
                return;
            }
            for (final Kept k : new ArrayList<>(kept))
            {
                if (k.read.author.equals(member) && Arrays.asList(k.read.ids).contains(messageId))
                {
                    look(group, kept, k);
                }
            }
            if (kept.isEmpty())
            {
                KEPT.remove(group);
            }
        }
    }

    /** Under LOCK: the maps past their 60 s go, in every group. */
    private static void sweep(final long now)
    {
        final Iterator<List<Kept>> groups = KEPT.values().iterator();
        while (groups.hasNext())
        {
            final List<Kept> kept = groups.next();
            final Iterator<Kept> it = kept.iterator();
            while (it.hasNext())
            {
                if (it.next().at + MAP_WAIT_MS <= now)
                {
                    it.remove();
                }
            }
            if (kept.isEmpty())
            {
                groups.remove();
            }
        }
    }

    /**
     * Under LOCK: the map k of the group looks for a text of its author under each of its ids. While one is missing it
     * waits on. Once it holds them all it is done, and they are bound as a whole when each is free, they open with one
     * block or with none, and their lengths and the SHA-256 of them put together, without their blocks, are the map's.
     */
    private static void look(final String group, final List<Kept> kept, final Kept k)
    {
        final Row[] found = new Row[k.read.ids.length];
        for (int i = 0; i < found.length; i++)
        {
            found[i] = rows.under(group, k.read.author, k.read.ids[i]);
            if (found[i] == null)
            {
                return;
            }
        }
        kept.remove(k);
        final long[] parts = new long[found.length];
        final ByteArrayOutputStream all = new ByteArrayOutputStream();
        byte[] block = null;
        for (int i = 0; i < found.length; i++)
        {
            final byte[] words = GroupTextBytes.of(found[i].words);
            if (!found[i].free || words == null)
            {
                return;
            }
            final int blockBytes = GroupWholeReceiver.blockBytes(words);
            final byte[] own = Arrays.copyOf(words, blockBytes);
            if (block == null)
            {
                block = own;
            }
            else if (!Arrays.equals(block, own))
            {
                return;
            }
            if (words.length - blockBytes != k.read.says.lengths[i])
            {
                return;
            }
            all.write(words, blockBytes, words.length - blockBytes);
            parts[i] = found[i].id;
        }
        final byte[] joined = all.toByteArray();
        if (!Arrays.equals(NgcHistSig.sha256Public(joined), k.read.says.sha))
        {
            return;
        }
        final ByteArrayOutputStream whole = new ByteArrayOutputStream();
        whole.write(block, 0, block.length);
        whole.write(joined, 0, joined.length);
        rows.bind(group, k.read.author, parts, new String(whole.toByteArray(), StandardCharsets.UTF_8), k.read.map);
    }
}
