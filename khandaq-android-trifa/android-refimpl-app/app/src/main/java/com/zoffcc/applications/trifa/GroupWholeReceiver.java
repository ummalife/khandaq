package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): what a member of this version makes of the texts of a group and of
 * the maps (02 6E, GroupWholeMap) their authors sent before them. The maps wait for their parts in the order they came,
 * at most MAPS_PER_MEMBER of one member and MAPS_PER_GROUP of the group, a new one pushing out the one that came first,
 * each for MAP_WAIT_MS from when it came. A text of a member is tried against the map of theirs that took a part, then
 * against those that took none, in the order they came: it is a map's next part when its UTF-8 has that part's length,
 * the block of a topic it opens with not counted, and, after the first part, it opens with the block the first opened
 * with. A map that took a part ends when a text of its author is not its next part; one that took none waits on. A map
 * that ends gives the texts it took back, each a message of its own; one that has all its parts makes a whole when the
 * SHA-256 of them put together, without their blocks, is the map's.
 *
 * <p>One receiver for each group, in memory alone (7.4: after a restart no map waits). It stores, shows and notifies
 * nothing itself: each call says what notifies and when, and which texts are a whole (Notice), and the app does it. A
 * text it takes holds its notification until a notice names it. The time is the app's, the same clock for every call;
 * a call first ends the maps past their 60 s, as the timer would have (tick).
 *
 * <p>tools/long-texts/build_long_text_vectors.py (Receiver: on_map, on_text, tick) is the same receiver of the live
 * path; LongTextVectorsTest holds the two together (wholeRuns).
 */
final class GroupWholeReceiver
{
    static final int MAPS_PER_MEMBER = 8;
    static final int MAPS_PER_GROUP = 64;
    static final long MAP_WAIT_MS = 60_000L;

    /**
     * What the app does: the rows notify at this time, as one message. For a whole, its rows in the order of its parts,
     * its words (the block of its first part and its parts put together without theirs) and its map as it came; for a
     * text of its own, its row alone, and no words and no map.
     */
    static final class Notice
    {
        final long at;
        final long[] rows;
        @Nullable
        final String words;
        @Nullable
        final byte[] map;

        Notice(final long at, final long[] rows, @Nullable final String words, @Nullable final byte[] map)
        {
            this.at = at;
            this.rows = rows;
            this.words = words;
            this.map = map;
        }
    }

    /** A text a map took: its row, the block of a topic it opens with and its part, its UTF-8 without the block. */
    private static final class Text
    {
        final long row;
        final byte[] block;
        final byte[] part;

        Text(final long row, final byte[] words)
        {
            this.row = row;
            block = Arrays.copyOf(words, blockBytes(words));
            part = Arrays.copyOfRange(words, block.length, words.length);
        }
    }

    /** A map that waits: its author, when it came, what it says, its bytes as they came, the texts it took. */
    private static final class Waiting
    {
        final String member;
        final long at;
        final GroupWholeMap.Read read;
        final byte[] packet;
        final List<Text> taken = new ArrayList<>();

        Waiting(final String member, final long at, final GroupWholeMap.Read read, final byte[] packet)
        {
            this.member = member;
            this.at = at;
            this.read = read;
            this.packet = packet;
        }
    }

    private final String groupId;
    private final List<Waiting> waiting = new ArrayList<>();

    GroupWholeReceiver(final String groupId)
    {
        this.groupId = groupId;
    }

    /**
     * A map of the group, the first length bytes of data, from member: the sender toxcore names, which is its author
     * (7.3). Dropped when its form is wrong (7.3 rule 1) or its signature does not verify with its author's key, when
     * that is known (rule 2, GroupWholeMap.admits). It pushes out the first of its author's when 8 of theirs wait, and
     * the first of the group's when 64 wait; their texts notify now.
     */
    synchronized List<Notice> map(@Nullable final String member, @Nullable final byte[] data, final int length,
                                  final long at)
    {
        final List<Notice> out = new ArrayList<>();
        expire(at, out);
        final GroupWholeMap.Read read = GroupWholeMap.read(data, length);
        if (read == null || member == null || !GroupWholeMap.admits(groupId, member, read))
        {
            return out;
        }
        final String author = member.toUpperCase(Locale.ROOT);
        final List<Waiting> theirs = theirs(author);
        if (theirs.size() >= MAPS_PER_MEMBER)
        {
            end(theirs.get(0), at, out);
        }
        if (waiting.size() >= MAPS_PER_GROUP)
        {
            end(waiting.get(0), at, out);
        }
        waiting.add(new Waiting(author, at, read, Arrays.copyOf(data, length)));
        return out;
    }

    /**
     * A text of member to the group, its words as toxcore gave them (UTF-8), stored as row: a private message is none,
     * and a copy of a text here, dropped before, never comes here (7.4). Taken as the next part of a map of theirs, it
     * holds its notification, and no notice names it yet unless it was the last part; not taken, it notifies now.
     */
    synchronized List<Notice> text(final long row, @Nullable final String member, final byte[] words, final long at)
    {
        final List<Notice> out = new ArrayList<>();
        expire(at, out);
        final Text text = new Text(row, words);
        final List<Waiting> theirs = (member == null) ? new ArrayList<>() : theirs(member.toUpperCase(Locale.ROOT));
        final List<Waiting> tried = new ArrayList<>();
        for (final Waiting w : theirs)
        {
            if (!w.taken.isEmpty())
            {
                tried.add(w);
            }
        }
        for (final Waiting w : theirs)
        {
            if (w.taken.isEmpty())
            {
                tried.add(w);
            }
        }
        for (final Waiting w : tried)
        {
            final int k = w.taken.size();
            if (text.part.length == w.read.lengths[k] && (k == 0 || Arrays.equals(text.block, w.taken.get(0).block)))
            {
                w.taken.add(text);
                if (k + 1 == w.read.lengths.length)
                {
                    waiting.remove(w);
                    finish(w, at, out);
                }
                return out;
            }
            if (k > 0)
            {
                end(w, at, out);
            }
        }
        out.add(new Notice(at, new long[]{row}, null, null));
        return out;
    }

    /** The timer: the maps whose 60 s are past by now end, in the order they came; their texts notify at that end. */
    synchronized List<Notice> tick(final long now)
    {
        final List<Notice> out = new ArrayList<>();
        expire(now, out);
        return out;
    }

    /** The client stops (7.4): every map ends now, as at its 60 s, and the texts it took notify now. */
    synchronized List<Notice> ends(final long now)
    {
        final List<Notice> out = new ArrayList<>();
        for (final Waiting w : new ArrayList<>(waiting))
        {
            end(w, now, out);
        }
        return out;
    }

    /** When the first of the maps that wait ends, its 60 s past, for the timer; -1 when none waits. */
    synchronized long firstEnd()
    {
        long first = -1L;
        for (final Waiting w : waiting)
        {
            if (first < 0 || w.at + MAP_WAIT_MS < first)
            {
                first = w.at + MAP_WAIT_MS;
            }
        }
        return first;
    }

    private void expire(final long now, final List<Notice> out)
    {
        for (final Waiting w : new ArrayList<>(waiting))
        {
            if (w.at + MAP_WAIT_MS <= now)
            {
                end(w, w.at + MAP_WAIT_MS, out);
            }
        }
    }

    private List<Waiting> theirs(final String author)
    {
        final List<Waiting> theirs = new ArrayList<>();
        for (final Waiting w : waiting)
        {
            if (w.member.equals(author))
            {
                theirs.add(w);
            }
        }
        return theirs;
    }

    /** A map that ends: the texts it took are messages of their own, each notified now. */
    private void end(final Waiting w, final long at, final List<Notice> out)
    {
        waiting.remove(w);
        for (final Text text : w.taken)
        {
            out.add(new Notice(at, new long[]{text.row}, null, null));
        }
    }

    /** A map with all its parts: a whole when their hash is the map's, its texts messages of their own otherwise. */
    private static void finish(final Waiting w, final long at, final List<Notice> out)
    {
        final ByteArrayOutputStream parts = new ByteArrayOutputStream();
        final long[] rows = new long[w.taken.size()];
        for (int i = 0; i < rows.length; i++)
        {
            parts.write(w.taken.get(i).part, 0, w.taken.get(i).part.length);
            rows[i] = w.taken.get(i).row;
        }
        if (!Arrays.equals(sha256(parts.toByteArray()), w.read.sha))
        {
            for (final long row : rows)
            {
                out.add(new Notice(at, new long[]{row}, null, null));
            }
            return;
        }
        final byte[] block = w.taken.get(0).block;
        final ByteArrayOutputStream words = new ByteArrayOutputStream();
        words.write(block, 0, block.length);
        words.write(parts.toByteArray(), 0, parts.size());
        out.add(new Notice(at, rows, new String(words.toByteArray(), StandardCharsets.UTF_8), w.packet));
    }

    /**
     * The bytes of the block of a topic the words open with (docs/DESIGN-group-topics.md 12.2, rule 4), as
     * ForumTopicRules.readBlock reads it, its line feed with it; 0 for none. A block is ASCII alone, so its bytes are
     * its characters.
     */
    static int blockBytes(final byte[] words)
    {
        final String text = new String(words, StandardCharsets.UTF_8);
        final ForumTopicRules.Block block = ForumTopicRules.readBlock(text);
        return (block.topic == null) ? 0 : text.length() - block.rest.length();
    }

    @Nullable
    private static byte[] sha256(final byte[] data)
    {
        try
        {
            return MessageDigest.getInstance("SHA-256").digest(data);
        }
        catch (NoSuchAlgorithmException e)
        {
            return null;
        }
    }
}
