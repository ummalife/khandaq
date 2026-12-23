package com.zoffcc.applications.trifa;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.TreeSet;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (task 41, DESIGN-ngc-signed-history-sync.md section 12 rules 6 and 7): the request to a member that holds
 * another member's file, 02 54. Its bytes are those of a REQUEST 01 14 in its list form (docs/LARGE-FILES.md section
 * 5), which every client reads, with the version 02 and the id 54: 44 bytes and 4 more for each chunk it lists, numbers
 * big-endian.
 *
 * <pre>magic(6) 66 77 88 11 34 35 | 02 | 54 | file_id(32) | count(4) | count chunk indices (4 each)</pre>
 *
 * A count of 0 and nothing after it asks for the whole file: its BEGIN, then its chunks. A count of 1 to 256 asks for
 * those chunks, and a chunk past the end of the file is left out. Any other length or count drops it, and so does a
 * list with no chunk of the file: it has no bitmap form. Every client before this drops it by its version and id.
 */
final class GroupFileHolderRequest
{
    static final byte NGC_PKT_HOLDER_REQUEST = 0x54;
    /** A request without a chunk, for the whole file. */
    static final int HEADER = 44;
    /** The most chunks one request lists: the most a REQUEST of any client lists. */
    static final int LISTED_MAX = 256;
    /** What a reader takes of a request for the whole file. */
    static final int[] WHOLE = new int[0];
    private static final int AT_FILE_ID = 8;
    private static final int AT_COUNT = 40;

    private GroupFileHolderRequest()
    {
    }

    static boolean isHolderRequest(@Nullable final byte[] data, final long length)
    {
        return length <= Integer.MAX_VALUE
               && NgcHistSigParser.isSignedPacket(data, (int) length, NGC_PKT_HOLDER_REQUEST);
    }

    /**
     * The request for the whole file when {@code chunks} is empty, else for the chunks it lists, at most
     * {@link #LISTED_MAX}; null when it cannot be one.
     */
    @Nullable
    static byte[] packet(@Nullable final byte[] fileId, @Nullable final int[] chunks)
    {
        if (fileId == null || fileId.length != GroupFileSignature.FILE_ID_SIZE || chunks == null
            || chunks.length > LISTED_MAX)
        {
            return null;
        }
        final ByteBuffer buf = ByteBuffer.allocate(HEADER + 4 * chunks.length);
        buf.put(NgcHistSigParser.MAGIC).put(NgcHistSigParser.VERSION_SIGNED).put(NGC_PKT_HOLDER_REQUEST).put(fileId);
        buf.putInt(chunks.length);
        for (final int chunk : chunks)
        {
            if (chunk < 0)
            {
                return null;
            }
            buf.putInt(chunk);
        }
        return buf.array();
    }

    /** The requests for the chunks {@code missing} lists, {@link #LISTED_MAX} a request, in their order. */
    static byte[][] packets(@Nullable final byte[] fileId, @Nullable final int[] missing)
    {
        if (missing == null || missing.length == 0)
        {
            return new byte[0][];
        }
        final byte[][] out = new byte[(missing.length + LISTED_MAX - 1) / LISTED_MAX][];
        for (int k = 0; k < out.length; k++)
        {
            final int from = k * LISTED_MAX;
            out[k] = packet(fileId, Arrays.copyOfRange(missing, from, Math.min(missing.length, from + LISTED_MAX)));
            if (out[k] == null)
            {
                return new byte[0][];
            }
        }
        return out;
    }

    /** The file a request asks for, its 32 bytes; null for a packet that is no request to a holder. */
    @Nullable
    static byte[] fileId(@Nullable final byte[] data, final int length)
    {
        return (isHolderRequest(data, length) && length >= HEADER) ? Arrays.copyOfRange(data, AT_FILE_ID, AT_COUNT)
                                                                   : null;
    }

    /**
     * What a request asks of a file of {@code totalChunks} chunks (rule 7): {@link #WHOLE}, or the chunks it lists that
     * the file has, each once and the lowest first. Null drops it: a length other than 44 and 4 bytes a chunk, a count
     * over 256, or not one chunk of the file.
     */
    @Nullable
    static int[] read(@Nullable final byte[] data, final int length, final int totalChunks)
    {
        if (!isHolderRequest(data, length) || length < HEADER)
        {
            return null;
        }
        final long count = u32(data, AT_COUNT);
        if (count > LISTED_MAX || length != HEADER + 4L * count)
        {
            return null;
        }
        if (count == 0)
        {
            return WHOLE;
        }
        final TreeSet<Integer> listed = new TreeSet<>();
        for (int k = 0; k < count; k++)
        {
            final long chunk = u32(data, HEADER + 4 * k);
            if (chunk < totalChunks)
            {
                listed.add((int) chunk);
            }
        }
        if (listed.isEmpty())
        {
            return null;
        }
        final int[] out = new int[listed.size()];
        int k = 0;
        for (final int chunk : listed)
        {
            out[k++] = chunk;
        }
        return out;
    }

    private static long u32(final byte[] data, final int at)
    {
        return ByteBuffer.wrap(data, at, 4).getInt() & 0xFFFFFFFFL;
    }
}
