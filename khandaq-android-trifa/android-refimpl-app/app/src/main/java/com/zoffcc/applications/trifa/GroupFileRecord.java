package com.zoffcc.applications.trifa;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (task 41, DESIGN-ngc-signed-history-sync.md section 12 rule 4): the record of a group file in the history,
 * 02 53: 499 bytes and the tail of the file's BEGIN, numbers big-endian.
 *
 * <pre>magic(6) 66 77 88 11 34 35 | 02 | 53 | file_id(32) | author_pub(32) | ts(8) | author name(25, zero padded)
 * | flags(1) | size(8) | sha256(32) | sig(64) | name(255, zero padded) | sha256(tail)(32) | n(2) | tail(n)</pre>
 *
 * Flags: bit 0, signed (sha256 and sig hold; zeros when not); bit 1, the member that sends it holds the whole file and
 * serves it (rule 7); bit 2, the tail is withheld: its hash goes, n is 0 and nothing follows. The other bits are 0
 * when sent and ignored when read. Every client before this drops the packet by its version and id.
 */
final class GroupFileRecord
{
    static final byte NGC_PKT_FILE_RECORD = 0x53;
    static final int AT_FILE_ID = 8;
    static final int AT_AUTHOR = 40;
    static final int AT_TS = 72;
    static final int AT_AUTHOR_NAME = 80;
    static final int AT_FLAGS = 105;
    static final int AT_SIZE = 106;
    static final int AT_SHA256 = 114;
    static final int AT_SIG = 146;
    static final int AT_NAME = 210;
    static final int AT_TAIL_SHA256 = 465;
    static final int AT_TAIL_LENGTH = 497;
    /** A record without its tail. */
    static final int HEADER_LENGTH = 499;
    static final int AUTHOR_NAME_FIELD = NgcHistSigParser.PEERNAME_SIZE;
    static final int FLAG_SIGNED = 0x01;
    static final int FLAG_HOLDS = 0x02;
    static final int FLAG_WITHHELD = 0x04;
    private static final int FLAGS_KNOWN = FLAG_SIGNED | FLAG_HOLDS | FLAG_WITHHELD;
    /** One serve carries at most this many records (rule 4). */
    static final int RECORDS_A_SERVE = 64;
    /** and at most this many bytes of their tails. */
    static final int TAILS_A_SERVE = 512 * 1024;
    private static final byte[] NO_BYTES_SHA256 = NgcHistSig.sha256Public(new byte[0]);

    /** A record as a reader takes it. */
    static final class Record
    {
        final byte[] fileId;
        /** Upper case, as a row keeps it (msg_id_hash). */
        final String fileIdHex;
        final byte[] authorPub;
        /** Upper case, as a row keeps it (tox_group_peer_pubkey). */
        final String authorHex;
        final long ts;
        /** The author's name field up to its first zero byte. */
        final byte[] authorName;
        /** Its flags, the bits this client knows. */
        final int flags;
        final long size;
        /** The hash of the file and the author's signature; null when the record is not signed. */
        @Nullable
        final byte[] sha256;
        @Nullable
        final byte[] sig;
        /** The name field up to its first zero byte, all 255 bytes when it has none. */
        final byte[] name;
        final byte[] tailSha256;
        /** The tail that came: none when it is withheld or the file has none. */
        final byte[] tail;

        Record(final byte[] fileId, final byte[] authorPub, final long ts, final byte[] authorName, final int flags,
               final long size, @Nullable final byte[] sha256, @Nullable final byte[] sig, final byte[] name,
               final byte[] tailSha256, final byte[] tail)
        {
            this.fileId = fileId;
            this.fileIdHex = NgcHskStore.toHex(fileId).toUpperCase(Locale.ROOT);
            this.authorPub = authorPub;
            this.authorHex = NgcHskStore.toHex(authorPub).toUpperCase(Locale.ROOT);
            this.ts = ts;
            this.authorName = authorName;
            this.flags = flags;
            this.size = size;
            this.sha256 = sha256;
            this.sig = sig;
            this.name = name;
            this.tailSha256 = tailSha256;
            this.tail = tail;
        }

        boolean signed()
        {
            return (flags & FLAG_SIGNED) != 0;
        }

        boolean holds()
        {
            return (flags & FLAG_HOLDS) != 0;
        }

        boolean withheld()
        {
            return (flags & FLAG_WITHHELD) != 0;
        }
    }

    private GroupFileRecord()
    {
    }

    /**
     * The record, or null when a field has the wrong size or the tail does not agree with its hash and the flags:
     * never a record that a reader drops.
     *
     * @param sha256     the hash of the file when {@code flags} say signed; ignored, zeros, when not
     * @param sig        the author's signature when signed; ignored, zeros, when not
     * @param name       the name field up to its first zero byte (it holds none), at most 255 bytes
     * @param tailSha256 the hash of the tail of the file's BEGIN, of no bytes when it has none
     * @param tail       the tail that goes: that tail, or none when it is withheld (bit 2) or there is none
     */
    @Nullable
    static byte[] packet(@Nullable final byte[] fileId, @Nullable final byte[] authorPub, final long ts,
                         @Nullable final byte[] authorName, final int flags, final long size,
                         @Nullable final byte[] sha256, @Nullable final byte[] sig, @Nullable final byte[] name,
                         @Nullable final byte[] tailSha256, @Nullable final byte[] tail)
    {
        if (fileId == null || fileId.length != GroupFileSignature.FILE_ID_SIZE || authorPub == null
            || authorPub.length != NgcHistSig.PUBKEY_SIZE || authorName == null
            || authorName.length > AUTHOR_NAME_FIELD || name == null || name.length > GroupFileSignature.NAME_FIELD
            || zeroIn(name) || tailSha256 == null || tailSha256.length != GroupFileSignature.SHA256_SIZE
            || tail == null || tail.length > GroupFileSignature.MAX_TAIL || (flags & ~FLAGS_KNOWN) != 0)
        {
            return null;
        }
        final boolean signed = (flags & FLAG_SIGNED) != 0;
        if (signed && (sha256 == null || sha256.length != GroupFileSignature.SHA256_SIZE || sig == null
                       || sig.length != NgcHistSigParser.SIGNATURE_SIZE))
        {
            return null;
        }
        if ((flags & FLAG_WITHHELD) != 0)
        {
            // Only a tail that is there is withheld: its hash goes, never the hash of no bytes.
            if (tail.length != 0 || Arrays.equals(tailSha256, NO_BYTES_SHA256))
            {
                return null;
            }
        }
        else if (!Arrays.equals(tailSha256, NgcHistSig.sha256Public(tail)))
        {
            return null;
        }
        final ByteBuffer b = ByteBuffer.allocate(HEADER_LENGTH + tail.length);
        b.put(NgcHistSigParser.MAGIC).put(NgcHistSigParser.VERSION_SIGNED).put(NGC_PKT_FILE_RECORD);
        b.put(fileId).put(authorPub).putLong(ts).put(Arrays.copyOf(authorName, AUTHOR_NAME_FIELD));
        b.put((byte) flags).putLong(size);
        b.put(signed ? sha256 : new byte[GroupFileSignature.SHA256_SIZE]);
        b.put(signed ? sig : new byte[NgcHistSigParser.SIGNATURE_SIZE]);
        b.put(Arrays.copyOf(name, GroupFileSignature.NAME_FIELD)).put(tailSha256);
        b.putShort((short) tail.length).put(tail);
        return b.array();
    }

    /** Whether a packet of a group is a record of a file (02 53), of the right length or not: it goes nowhere else. */
    static boolean isFileRecord(@Nullable final byte[] data, final long length)
    {
        return length <= Integer.MAX_VALUE
               && NgcHistSigParser.isSignedPacket(data, (int) length, NGC_PKT_FILE_RECORD);
    }

    /**
     * The record as a reader takes it, or null to drop it (rule 5): a length other than 499 and n, an n over 12,303, a
     * withheld tail with an n other than 0 or the hash of no bytes, a tail that came whose bytes do not have its hash.
     */
    @Nullable
    static Record read(@Nullable final byte[] data, final int length)
    {
        if (data == null || length < HEADER_LENGTH || length > data.length
            || !NgcHistSigParser.isSignedPacket(data, length, NGC_PKT_FILE_RECORD))
        {
            return null;
        }
        final int n = ((data[AT_TAIL_LENGTH] & 0xFF) << 8) | (data[AT_TAIL_LENGTH + 1] & 0xFF);
        if (n > GroupFileSignature.MAX_TAIL || length != HEADER_LENGTH + n)
        {
            return null;
        }
        final int flags = data[AT_FLAGS] & FLAGS_KNOWN;
        final byte[] tailSha256 = Arrays.copyOfRange(data, AT_TAIL_SHA256, AT_TAIL_LENGTH);
        final byte[] tail = Arrays.copyOfRange(data, HEADER_LENGTH, length);
        if ((flags & FLAG_WITHHELD) != 0)
        {
            if (n != 0 || Arrays.equals(tailSha256, NO_BYTES_SHA256))
            {
                return null;
            }
        }
        else if (!Arrays.equals(tailSha256, NgcHistSig.sha256Public(tail)))
        {
            return null;
        }
        final boolean signed = (flags & FLAG_SIGNED) != 0;
        return new Record(Arrays.copyOfRange(data, AT_FILE_ID, AT_AUTHOR), Arrays.copyOfRange(data, AT_AUTHOR, AT_TS),
                          ByteBuffer.wrap(data, AT_TS, 8).getLong(),
                          upToZero(data, AT_AUTHOR_NAME, AUTHOR_NAME_FIELD), flags,
                          ByteBuffer.wrap(data, AT_SIZE, 8).getLong(),
                          signed ? Arrays.copyOfRange(data, AT_SHA256, AT_SIG) : null,
                          signed ? Arrays.copyOfRange(data, AT_SIG, AT_NAME) : null,
                          upToZero(data, AT_NAME, GroupFileSignature.NAME_FIELD), tailSha256, tail);
    }

    // =============================================================================================
    // The cap of one serve (rule 4)
    // =============================================================================================

    /** What one file of a serve gets: no record, or a record bare (no tail), with its tail, or withholding it. */
    enum Served
    {
        NO_RECORD, BARE, TAIL, WITHHELD
    }

    /** A file a serve may give a record. */
    static final class Candidate
    {
        /** The ts of its record. */
        final long ts;
        /** The length of the tail of its BEGIN, 0 for none. */
        final int tailLength;
        final boolean signed;
        /** In the long catch-up of NETWORK.md C6 (older than the 130 minutes), which sends signed records only. */
        final boolean longCatchUp;

        Candidate(final long ts, final int tailLength, final boolean signed, final boolean longCatchUp)
        {
            this.ts = ts;
            this.tailLength = tailLength;
            this.signed = signed;
            this.longCatchUp = longCatchUp;
        }
    }

    /**
     * Which files of one serve get a record, in the order given (rule 4, the serve-cap cases of section 9): the newest
     * 64 by ts, those of the same ts in the order given, of which those of the long catch-up only when signed. The
     * newest of them carry their tails while all the tails of the serve stay within 512 KiB; from the first whose tail
     * would pass that, every older one withholds its tail. A new member's session withholds every tail. A file without
     * a tail is bare and spends nothing.
     */
    static Served[] ofServe(final List<Candidate> files, final boolean session)
    {
        final Served[] out = new Served[files.size()];
        Arrays.fill(out, Served.NO_RECORD);
        final List<Integer> allowed = new ArrayList<>();
        for (int i = 0; i < files.size(); i++)
        {
            final Candidate f = files.get(i);
            if (f.signed || !f.longCatchUp)
            {
                allowed.add(i);
            }
        }
        // A stable sort: those of the same ts keep the order given.
        allowed.sort((a, b) -> Long.compare(files.get(b).ts, files.get(a).ts));
        long spent = 0L;
        boolean withholding = session;
        for (int k = 0; k < Math.min(RECORDS_A_SERVE, allowed.size()); k++)
        {
            final int i = allowed.get(k);
            final int tail = files.get(i).tailLength;
            if (tail == 0)
            {
                out[i] = Served.BARE;
            }
            else if (withholding || spent + tail > TAILS_A_SERVE)
            {
                out[i] = Served.WITHHELD;
                withholding = true;
            }
            else
            {
                out[i] = Served.TAIL;
                spent += tail;
            }
        }
        return out;
    }

    private static boolean zeroIn(final byte[] bytes)
    {
        for (final byte b : bytes)
        {
            if (b == 0)
            {
                return true;
            }
        }
        return false;
    }

    private static byte[] upToZero(final byte[] data, final int at, final int field)
    {
        int end = at;
        while (end < at + field && data[end] != 0)
        {
            end++;
        }
        return Arrays.copyOfRange(data, at, end);
    }
}
