package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import static com.zoffcc.applications.trifa.GroupFileRecord.Served.BARE;
import static com.zoffcc.applications.trifa.GroupFileRecord.Served.NO_RECORD;
import static com.zoffcc.applications.trifa.GroupFileRecord.Served.TAIL;
import static com.zoffcc.applications.trifa.GroupFileRecord.Served.WITHHELD;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.AUTHOR_A;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.FILE_ID;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.FILE_TS;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.GROUP_A;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.PHOTO;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.PHOTO_TAIL;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.SIG_PATTERN;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.VIDEO_TAIL;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.hex;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.sha256;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.utf8;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 41, DESIGN-ngc-signed-history-sync.md section 12, rules 4 and 5): the record of a group file, 02 53.
 * Its bytes are those of the shared vectors (ngc_histsync_vectors.py, file-record-*), a reader takes them back and
 * drops what rule 5 drops, a record a reader would drop is never built, and the cap of one serve gives what the
 * serve-cap cases of section 9 say.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GroupFileRecordTest
{
    private static final byte[] AUTHOR_NAME = "Author".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] PHOTO_NAME = utf8("photo_20261222_101500.jpg");
    private static final byte[] FILM_NAME = utf8("film.mp4");
    /** docs/LARGE-FILES.md section 11.3: the most a tail holds. */
    private static final int MAX_TAIL = 15 + 12_288;
    private static final long FILM_SIZE = (1L << 32) + 1L;

    @Test
    public void the_records_are_those_of_the_shared_vectors()
    {
        final byte[] signed = signedWithTail();
        assertEquals("3d6b5e18c6d2ef01ea825babc5a8139827baa74745d077c574afedffd91cdff8", hex(sha256(signed)));
        assertEquals(499 + PHOTO_TAIL.length, signed.length);
        final byte[] unsigned = GroupFileRecord.packet(FILE_ID, AUTHOR_A, FILE_TS, AUTHOR_NAME, 0x00, FILM_SIZE, null,
                                                       null, FILM_NAME, sha256(VIDEO_TAIL), VIDEO_TAIL);
        assertNotNull(unsigned);
        assertEquals("9b5497664388cc3961b8a62d5cadf770bd9cea4a46714a80b4124260ed7d6b57", hex(sha256(unsigned)));
        // Not signed: zeros go, whatever hash and signature are given.
        assertArrayEquals(unsigned, GroupFileRecord.packet(FILE_ID, AUTHOR_A, FILE_TS, AUTHOR_NAME, 0x00, FILM_SIZE,
                                                           sha256(PHOTO), SIG_PATTERN, FILM_NAME, sha256(VIDEO_TAIL),
                                                           VIDEO_TAIL));
        final byte[] withheld = withheld();
        assertEquals("0829d97cce80df41e5410da5f21e135b7471eeb261232ab6d16e1e70702a4b41", hex(sha256(withheld)));
        assertEquals(499, withheld.length);

        // Where the table of rule 4 puts each field.
        assertEquals(0x02, signed[6]);
        assertEquals(0x53, signed[7]);
        assertArrayEquals(FILE_ID, Arrays.copyOfRange(signed, 8, 40));
        assertArrayEquals(AUTHOR_A, Arrays.copyOfRange(signed, 40, 72));
        assertEquals(FILE_TS, ByteBuffer.wrap(signed, 72, 8).getLong());
        assertEquals(0x03, signed[105]);
        assertEquals(PHOTO.length, ByteBuffer.wrap(signed, 106, 8).getLong());
        assertArrayEquals(sha256(PHOTO), Arrays.copyOfRange(signed, 114, 146));
        assertArrayEquals(SIG_PATTERN, Arrays.copyOfRange(signed, 146, 210));
        assertArrayEquals(sha256(PHOTO_TAIL), Arrays.copyOfRange(withheld, 465, 497));
        assertEquals(PHOTO_TAIL.length, ByteBuffer.wrap(signed, 497, 2).getShort());
        assertEquals(0, ByteBuffer.wrap(withheld, 497, 2).getShort());

        final GroupFileRecord.Record r = GroupFileRecord.read(signed, signed.length);
        assertNotNull(r);
        assertArrayEquals(FILE_ID, r.fileId);
        assertEquals(hex(FILE_ID).toUpperCase(Locale.ROOT), r.fileIdHex);
        assertArrayEquals(AUTHOR_A, r.authorPub);
        assertEquals("AA".repeat(32), r.authorHex);
        assertEquals(FILE_TS, r.ts);
        assertArrayEquals(AUTHOR_NAME, r.authorName);
        assertTrue(r.signed());
        assertTrue(r.holds());
        assertFalse(r.withheld());
        assertEquals(PHOTO.length, r.size);
        assertArrayEquals(sha256(PHOTO), r.sha256);
        assertArrayEquals(SIG_PATTERN, r.sig);
        assertArrayEquals(PHOTO_NAME, r.name);
        assertArrayEquals(sha256(PHOTO_TAIL), r.tailSha256);
        assertArrayEquals(PHOTO_TAIL, r.tail);

        final GroupFileRecord.Record u = GroupFileRecord.read(unsigned, unsigned.length);
        assertNotNull(u);
        assertFalse(u.signed());
        assertFalse(u.holds());
        assertNull(u.sha256);
        assertNull(u.sig);
        assertEquals(FILM_SIZE, u.size);
        assertArrayEquals(FILM_NAME, u.name);
        assertArrayEquals(VIDEO_TAIL, u.tail);

        final GroupFileRecord.Record w = GroupFileRecord.read(withheld, withheld.length);
        assertNotNull(w);
        assertTrue(w.signed());
        assertTrue(w.withheld());
        assertFalse(w.holds());
        assertEquals(0, w.tail.length);
        assertArrayEquals(sha256(PHOTO_TAIL), w.tailSha256);

        // A record goes nowhere a signature goes, nor the other way round.
        final byte[] signature = GroupFileSignature.packet(FILE_ID, FILE_TS, sha256(PHOTO), SIG_PATTERN);
        assertNotNull(signature);
        assertTrue(GroupFileRecord.isFileRecord(withheld, withheld.length));
        assertFalse(GroupFileSignature.isFileSignature(withheld, withheld.length));
        assertFalse(GroupFileRecord.isFileRecord(signature, signature.length));
        assertNull(GroupFileRecord.read(signature, signature.length));
    }

    @Test
    public void a_reader_drops_what_rule_5_drops()
    {
        final byte[] signed = signedWithTail();
        final byte[] withheld = withheld();
        // A length that is not 499 and n: short of its tail, a byte over it, less than 499.
        assertNull(GroupFileRecord.read(signed, signed.length - 1));
        assertNull(GroupFileRecord.read(Arrays.copyOf(signed, signed.length + 1), signed.length + 1));
        assertNull(GroupFileRecord.read(Arrays.copyOf(withheld, 498), 498));
        // A length the buffer does not hold.
        assertNull(GroupFileRecord.read(signed, signed.length + 1));
        assertNull(GroupFileRecord.read(null, 499));

        // An n over 12,303, its bytes with their hash.
        assertNull(GroupFileRecord.read(withTail(signed, new byte[MAX_TAIL + 1]), 499 + MAX_TAIL + 1));
        final byte[] most = withTail(signed, new byte[MAX_TAIL]);
        assertNotNull(GroupFileRecord.read(most, most.length));

        // Bit 2 with a tail after it, and bit 2 with the hash of no bytes.
        final byte[] tailAfter = signed.clone();
        tailAfter[105] = 0x07;
        assertNull(GroupFileRecord.read(tailAfter, tailAfter.length));
        final byte[] noBytes = withheld.clone();
        System.arraycopy(sha256(new byte[0]), 0, noBytes, 465, 32);
        assertNull(GroupFileRecord.read(noBytes, noBytes.length));
        // Bit 2 clear, its tail not of its hash.
        final byte[] otherTail = signed.clone();
        otherTail[otherTail.length - 1] ^= 0x01;
        assertNull(GroupFileRecord.read(otherTail, otherTail.length));
        final byte[] noTail = withheld.clone();
        noTail[105] = 0x01;
        assertNull(GroupFileRecord.read(noTail, noTail.length));

        // Another version or id.
        final byte[] v1 = signed.clone();
        v1[6] = 0x01;
        assertNull(GroupFileRecord.read(v1, v1.length));
        final byte[] id52 = signed.clone();
        id52[7] = 0x52;
        assertNull(GroupFileRecord.read(id52, id52.length));

        // The bits this client does not know are read as none.
        final byte[] unknownBits = withheld.clone();
        unknownBits[105] = (byte) 0xFD;
        final GroupFileRecord.Record r = GroupFileRecord.read(unknownBits, unknownBits.length);
        assertNotNull(r);
        assertEquals(0x05, r.flags);
    }

    @Test
    public void a_record_a_reader_would_drop_is_never_built()
    {
        final byte[] photoTailSha = sha256(PHOTO_TAIL);
        // A tail withheld that goes, a tail withheld that is none, a tail not of its hash.
        assertNull(build(0x05, PHOTO_NAME, AUTHOR_NAME, photoTailSha, PHOTO_TAIL));
        assertNull(build(0x05, PHOTO_NAME, AUTHOR_NAME, sha256(new byte[0]), new byte[0]));
        assertNull(build(0x01, PHOTO_NAME, AUTHOR_NAME, sha256(VIDEO_TAIL), PHOTO_TAIL));
        assertNull(build(0x01, PHOTO_NAME, AUTHOR_NAME, photoTailSha, new byte[0]));
        // A tail over 12,303 bytes.
        final byte[] over = new byte[MAX_TAIL + 1];
        assertNull(build(0x01, PHOTO_NAME, AUTHOR_NAME, sha256(over), over));
        // A name with a zero byte in it would be read shorter; one of 256 bytes does not fit; one of 255 does, whole.
        assertNull(build(0x01, utf8("a\u0000b.jpg"), AUTHOR_NAME, photoTailSha, PHOTO_TAIL));
        final byte[] longName = new byte[256];
        Arrays.fill(longName, (byte) 'n');
        assertNull(build(0x01, longName, AUTHOR_NAME, photoTailSha, PHOTO_TAIL));
        final byte[] fullName = Arrays.copyOf(longName, 255);
        final byte[] full = build(0x01, fullName, AUTHOR_NAME, photoTailSha, PHOTO_TAIL);
        assertNotNull(full);
        assertArrayEquals(fullName, GroupFileRecord.read(full, full.length).name);
        // An author's name of 26 bytes does not fit its 25.
        assertNull(build(0x01, PHOTO_NAME, new byte[26], photoTailSha, PHOTO_TAIL));
        assertNotNull(build(0x01, PHOTO_NAME, utf8("A".repeat(25)), photoTailSha, PHOTO_TAIL));
        // A bit this client does not know.
        assertNull(build(0x08, PHOTO_NAME, AUTHOR_NAME, photoTailSha, PHOTO_TAIL));
        // Signed without a hash or a signature of their size; fields of other sizes.
        assertNull(GroupFileRecord.packet(FILE_ID, AUTHOR_A, FILE_TS, AUTHOR_NAME, 0x01, PHOTO.length, null,
                                          SIG_PATTERN, PHOTO_NAME, photoTailSha, PHOTO_TAIL));
        assertNull(GroupFileRecord.packet(FILE_ID, AUTHOR_A, FILE_TS, AUTHOR_NAME, 0x01, PHOTO.length, sha256(PHOTO),
                                          Arrays.copyOf(SIG_PATTERN, 63), PHOTO_NAME, photoTailSha, PHOTO_TAIL));
        assertNull(GroupFileRecord.packet(Arrays.copyOf(FILE_ID, 31), AUTHOR_A, FILE_TS, AUTHOR_NAME, 0x01,
                                          PHOTO.length, sha256(PHOTO), SIG_PATTERN, PHOTO_NAME, photoTailSha,
                                          PHOTO_TAIL));
        assertNull(GroupFileRecord.packet(FILE_ID, Arrays.copyOf(AUTHOR_A, 33), FILE_TS, AUTHOR_NAME, 0x01,
                                          PHOTO.length, sha256(PHOTO), SIG_PATTERN, PHOTO_NAME, photoTailSha,
                                          PHOTO_TAIL));

        // A file without a tail: no bytes, and the hash of no bytes.
        final byte[] bare = build(0x01, PHOTO_NAME, AUTHOR_NAME, sha256(new byte[0]), new byte[0]);
        assertNotNull(bare);
        assertEquals(499, bare.length);
        final GroupFileRecord.Record b = GroupFileRecord.read(bare, bare.length);
        assertNotNull(b);
        assertFalse(b.withheld());
        assertEquals(0, b.tail.length);
    }

    @Test
    public void the_pre_image_from_the_hash_of_a_tail_is_that_of_the_tail()
    {
        // file-photo-with-tail, through the hash of its tail, as a record that withholds it gives it.
        final byte[] pre = GroupFileSignature.preimageOfTailHash(GROUP_A, AUTHOR_A, FILE_ID, FILE_TS, PHOTO.length,
                                                                 sha256(PHOTO), PHOTO_NAME, sha256(PHOTO_TAIL));
        assertNotNull(pre);
        assertEquals("2ccf2f74d149e32fe479d5491ae5d5fe71e8d64e8e8d6b4cd1536e5f077b1275", hex(sha256(pre)));
        assertArrayEquals(GroupFileSignature.preimage(GROUP_A, AUTHOR_A, FILE_ID, FILE_TS, PHOTO.length,
                                                      sha256(PHOTO), PHOTO_NAME, PHOTO_TAIL), pre);
        assertNull(GroupFileSignature.preimageOfTailHash(GROUP_A, AUTHOR_A, FILE_ID, FILE_TS, PHOTO.length,
                                                         sha256(PHOTO), PHOTO_NAME, new byte[31]));
        assertNull(GroupFileSignature.preimageOfTailHash(GROUP_A, AUTHOR_A, FILE_ID, FILE_TS, PHOTO.length,
                                                         sha256(PHOTO), PHOTO_NAME, null));
    }

    @Test
    public void the_cap_of_a_serve_is_that_of_the_serve_cap_cases()
    {
        final int full = MAX_TAIL;
        assertCap("serve-cap-few", false,
                  join(served(1, 5_000, FILE_TS), served(1, 0, FILE_TS - 60), served(1, full, FILE_TS - 120)),
                  TAIL, BARE, TAIL);
        assertCap("serve-cap-64-records", false, served(70, 4_000, FILE_TS), times(64, TAIL, 6, NO_RECORD));
        assertCap("serve-cap-512-kib", false, served(64, full, FILE_TS), times(42, TAIL, 22, WITHHELD));
        assertCap("serve-cap-withheld-after", false,
                  join(served(43, full, FILE_TS), served(1, 1_000, FILE_TS - 43 * 60)), times(42, TAIL, 2, WITHHELD));
        assertCap("serve-cap-long-signed-only", false,
                  join(served(2, 5_000, FILE_TS, false, false), served(1, 5_000, FILE_TS - 120, true, true),
                       served(1, 5_000, FILE_TS - 180, false, true), served(1, 5_000, FILE_TS - 240, true, true)),
                  TAIL, TAIL, TAIL, NO_RECORD, TAIL);
        assertCap("serve-cap-by-time", false, join(served(1, 5_000, FILE_TS - 64 * 60), served(64, 5_000, FILE_TS)),
                  times(1, NO_RECORD, 64, TAIL));
        assertCap("serve-cap-session", true,
                  join(served(1, 5_000, FILE_TS), served(1, 0, FILE_TS - 60), served(1, full, FILE_TS - 120)),
                  WITHHELD, BARE, WITHHELD);
        assertCap("serve-cap-session-64", true, served(66, 5_000, FILE_TS), times(64, WITHHELD, 2, NO_RECORD));
        // None.
        assertEquals(0, GroupFileRecord.ofServe(Collections.emptyList(), false).length);
    }

    // ---- values ----

    private static byte[] signedWithTail()
    {
        final byte[] p = build(0x03, PHOTO_NAME, AUTHOR_NAME, sha256(PHOTO_TAIL), PHOTO_TAIL);
        assertNotNull(p);
        return p;
    }

    private static byte[] withheld()
    {
        final byte[] p = build(0x05, PHOTO_NAME, AUTHOR_NAME, sha256(PHOTO_TAIL), new byte[0]);
        assertNotNull(p);
        return p;
    }

    private static byte[] build(final int flags, final byte[] name, final byte[] authorName, final byte[] tailSha256,
                                final byte[] tail)
    {
        return GroupFileRecord.packet(FILE_ID, AUTHOR_A, FILE_TS, authorName, flags, PHOTO.length, sha256(PHOTO),
                                      SIG_PATTERN, name, tailSha256, tail);
    }

    /** The record with another tail after its 499 bytes, n and the hash said for it. */
    private static byte[] withTail(final byte[] record, final byte[] tail)
    {
        final byte[] out = Arrays.copyOf(record, 499 + tail.length);
        System.arraycopy(sha256(tail), 0, out, 465, 32);
        out[497] = (byte) (tail.length >>> 8);
        out[498] = (byte) tail.length;
        System.arraycopy(tail, 0, out, 499, tail.length);
        return out;
    }

    /** ngc_histsync_vectors.served: count files a minute apart, the newest first, each with a tail of that length. */
    private static List<GroupFileRecord.Candidate> served(final int count, final int tail, final long newest)
    {
        return served(count, tail, newest, true, false);
    }

    private static List<GroupFileRecord.Candidate> served(final int count, final int tail, final long newest,
                                                          final boolean signed, final boolean longCatchUp)
    {
        final List<GroupFileRecord.Candidate> out = new ArrayList<>();
        for (int i = 0; i < count; i++)
        {
            out.add(new GroupFileRecord.Candidate(newest - 60L * i, tail, signed, longCatchUp));
        }
        return out;
    }

    @SafeVarargs
    private static List<GroupFileRecord.Candidate> join(final List<GroupFileRecord.Candidate>... parts)
    {
        final List<GroupFileRecord.Candidate> out = new ArrayList<>();
        for (final List<GroupFileRecord.Candidate> p : parts)
        {
            out.addAll(p);
        }
        return out;
    }

    private static GroupFileRecord.Served[] times(final int first, final GroupFileRecord.Served a, final int second,
                                                  final GroupFileRecord.Served b)
    {
        final GroupFileRecord.Served[] out = new GroupFileRecord.Served[first + second];
        Arrays.fill(out, 0, first, a);
        Arrays.fill(out, first, first + second, b);
        return out;
    }

    private static void assertCap(final String name, final boolean session, final List<GroupFileRecord.Candidate> files,
                                  final GroupFileRecord.Served... want)
    {
        assertArrayEquals(name, want, GroupFileRecord.ofServe(files, session));
    }
}
