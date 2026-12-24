package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;

import java.nio.charset.CharacterCodingException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * KHANDAQ (task 50, docs/LONG-TEXTS.md 6.2): an edit of a text to a person longer than the packet 186 of version 1
 * carries (HelperMessageEdit.MAX_EDIT_TEXT_BYTES) goes as version 2: its UTF-8 cut every 1331 bytes, through a character
 * where one falls there, in up to 16 packets sent at once, in order, which the receiver puts together again.
 *
 * <pre>
 *   [0]=186  [1..2]='K','Q'  [3]=2  [4..35]=msgV3 hash of the text it changes  [36..39]=edit time, unix seconds, u32 BE
 *   [40]=index of the packet, from 0  [41]=count of packets, 1 to 16  [42..]=the slice, 1 to 1331 bytes
 * </pre>
 *
 * A client before this version reads only version 1 and drops these packets: an edit longer than 1300 bytes reaches
 * only clients of this version (6.3).
 */
final class EditSlices
{
    static final byte VERSION = 2;
    static final int HEADER_BYTES = 42;
    static final int SLICE_BYTES = 1331;
    static final int COUNT_MAX = 16;
    /** The longest edit version 2 carries: 16 slices of 1331 bytes. */
    static final int TEXT_BYTES_MAX = SLICE_BYTES * COUNT_MAX;
    /** Edits being put together at once, for one friend and in all. */
    static final int ASSEMBLIES_PER_FRIEND = 2;
    static final int ASSEMBLIES_ALL = 16;
    /** An edit being put together that is fed nothing for this long is dropped. */
    static final long ASSEMBLY_IDLE_MS = 60_000L;

    private static final int HASH_BYTES = 32;

    private EditSlices()
    {
    }

    /** An edit as its packets carry it: the version, the hash of the text it changes, its time and its new words. */
    static final class Edit
    {
        final int version;
        /** Upper case hex. */
        final String hashHex;
        /** Unix seconds. */
        final long editTs;
        final String text;

        Edit(final int version, final String hashHex, final long editTs, final String text)
        {
            this.version = version;
            this.hashHex = hashHex;
            this.editTs = editTs;
            this.text = text;
        }
    }

    /**
     * The packets of version 2 of an edit whose new words are {@code text} (UTF-8), to the text of {@code hash}, made at
     * {@code editTsSec}; null for a hash of another length, no words, or more than {@link #TEXT_BYTES_MAX} bytes.
     */
    @Nullable
    static List<byte[]> packets(@Nullable final byte[] hash, final long editTsSec, @Nullable final byte[] text)
    {
        if ((hash == null) || (hash.length != HASH_BYTES) || (text == null) || (text.length == 0)
            || (text.length > TEXT_BYTES_MAX))
        {
            return null;
        }
        final int count = (text.length + SLICE_BYTES - 1) / SLICE_BYTES;
        final List<byte[]> packets = new ArrayList<>(count);
        for (int index = 0; index < count; index++)
        {
            final int from = index * SLICE_BYTES;
            final int bytes = Math.min(SLICE_BYTES, text.length - from);
            final byte[] packet = new byte[HEADER_BYTES + bytes];
            packet[0] = (byte) HelperMessageEdit.PKT_MSG_EDIT;
            packet[1] = 'K';
            packet[2] = 'Q';
            packet[3] = VERSION;
            System.arraycopy(hash, 0, packet, 4, HASH_BYTES);
            packet[36] = (byte) ((editTsSec >> 24) & 0xff);
            packet[37] = (byte) ((editTsSec >> 16) & 0xff);
            packet[38] = (byte) ((editTsSec >> 8) & 0xff);
            packet[39] = (byte) (editTsSec & 0xff);
            packet[40] = (byte) index;
            packet[41] = (byte) count;
            System.arraycopy(text, from, packet, HEADER_BYTES, bytes);
            packets.add(packet);
        }
        return packets;
    }

    /**
     * The edits of version 2 being put together, by friend, hash and time (6.2, the receiver's rules 1 to 4). Any thread.
     */
    static final class Assembler
    {
        private static final class Assembly
        {
            final long friendNumber;
            final int count;
            final byte[][] slices;
            int have;
            int bytes;
            long fedMs;

            Assembly(final long friendNumber, final int count, final long now)
            {
                this.friendNumber = friendNumber;
                this.count = count;
                this.slices = new byte[count][];
                this.fedMs = now;
            }
        }

        private final Map<String, Assembly> assemblies = new HashMap<>();

        /**
         * One packet 186 of version 2 from {@code friendNumber} at {@code now}: the edit once its last slice came, else
         * null. Dropped: a packet shorter than 43 bytes, with a count of 0 or more than 16, an index not below its count
         * or a slice of more than 1331 bytes; a slice whose count differs from the first one's, and one held already;
         * an edit whose words are not UTF-8.
         */
        @Nullable
        synchronized Edit feed(final long friendNumber, @Nullable final byte[] data, final int length, final long now)
        {
            if ((data == null) || (length < HEADER_BYTES + 1) || (length > data.length)
                || ((data[0] & 0xff) != HelperMessageEdit.PKT_MSG_EDIT) || (data[1] != 'K') || (data[2] != 'Q')
                || (data[3] != VERSION))
            {
                return null;
            }
            final int index = data[40] & 0xff;
            final int count = data[41] & 0xff;
            if ((count == 0) || (count > COUNT_MAX) || (index >= count) || ((length - HEADER_BYTES) > SLICE_BYTES))
            {
                return null;
            }
            dropIdle(now);
            final String hashHex = hex(data, 4, HASH_BYTES);
            final long editTs = ((long) (data[36] & 0xff) << 24) | ((data[37] & 0xff) << 16) | ((data[38] & 0xff) << 8)
                                | (data[39] & 0xff);
            final String key = friendNumber + ":" + hashHex + ":" + editTs;
            Assembly assembly = assemblies.get(key);
            if (assembly == null)
            {
                makeRoomFor(friendNumber);
                assembly = new Assembly(friendNumber, count, now);
                assemblies.put(key, assembly);
            }
            else if ((assembly.count != count) || (assembly.slices[index] != null))
            {
                return null;
            }
            assembly.slices[index] = Arrays.copyOfRange(data, HEADER_BYTES, length);
            assembly.have++;
            assembly.bytes += length - HEADER_BYTES;
            assembly.fedMs = now;
            if (assembly.have < assembly.count)
            {
                return null;
            }
            assemblies.remove(key);
            final byte[] joined = new byte[assembly.bytes];
            int at = 0;
            for (final byte[] slice : assembly.slices)
            {
                System.arraycopy(slice, 0, joined, at, slice.length);
                at += slice.length;
            }
            try
            {
                return new Edit(VERSION, hashHex, editTs, MessageChunker.strictUtf8(joined, 0, joined.length));
            }
            catch (CharacterCodingException e)
            {
                return null;
            }
        }

        /** How many edits are being put together now. */
        synchronized int size()
        {
            return assemblies.size();
        }

        private void dropIdle(final long now)
        {
            final Iterator<Assembly> it = assemblies.values().iterator();
            while (it.hasNext())
            {
                if ((now - it.next().fedMs) >= ASSEMBLY_IDLE_MS)
                {
                    it.remove();
                }
            }
        }

        /** A new edit pushes out the one fed longest ago: of its friend past 2 of theirs, of anyone past 16 in all. */
        private void makeRoomFor(final long friendNumber)
        {
            while (countOf(friendNumber) >= ASSEMBLIES_PER_FRIEND)
            {
                assemblies.remove(fedLongestAgo(friendNumber));
            }
            while (assemblies.size() >= ASSEMBLIES_ALL)
            {
                assemblies.remove(fedLongestAgo(null));
            }
        }

        private int countOf(final long friendNumber)
        {
            int count = 0;
            for (final Assembly assembly : assemblies.values())
            {
                if (assembly.friendNumber == friendNumber)
                {
                    count++;
                }
            }
            return count;
        }

        /** The key of the edit fed longest ago, of {@code friendNumber} or, with null, of anyone. */
        private String fedLongestAgo(@Nullable final Long friendNumber)
        {
            String key = null;
            long fedMs = Long.MAX_VALUE;
            for (final Map.Entry<String, Assembly> entry : assemblies.entrySet())
            {
                final Assembly assembly = entry.getValue();
                if (((friendNumber == null) || (assembly.friendNumber == friendNumber)) && (assembly.fedMs < fedMs))
                {
                    fedMs = assembly.fedMs;
                    key = entry.getKey();
                }
            }
            return key;
        }
    }

    static String hex(final byte[] data, final int offset, final int length)
    {
        final StringBuilder out = new StringBuilder(length * 2);
        for (int i = offset; i < offset + length; i++)
        {
            out.append(String.format(Locale.ROOT, "%02X", data[i] & 0xff));
        }
        return out.toString();
    }
}
