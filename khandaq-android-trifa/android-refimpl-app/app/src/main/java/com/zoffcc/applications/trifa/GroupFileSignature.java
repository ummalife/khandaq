package com.zoffcc.applications.trifa;

import android.util.Log;

import com.zoffcc.applications.sorm.GroupMessage;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

import androidx.annotation.Nullable;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TrifaToxService.orma;

/**
 * KHANDAQ (task 41, DESIGN-ngc-signed-history-sync.md section 12, rules 1 to 3): the author's signature of a group
 * file, 02 52. A file larger than one packet goes through the history as nothing, so a member who was away got the
 * caption another member relayed and not the picture. Signed by its author, a record of the file can name the author
 * and bring the file's bytes from any member that holds them (rules 4 to 7). The author signs, with its
 * history-signing key, the file's id, time, size, the hash of its bytes, of its name and of the tail of its BEGIN:
 *
 * <pre>"KQ-FILESIG-1" || group_id(32) || author_pub(32) || file_id(32) || ts(8) || size(8)
 * || sha256(file)(32) || sha256(name)(32) || sha256(tail)(32)</pre>
 *
 * and sends it right after each BEGIN (01 12) or 01 11 of the file, to the same recipients:
 *
 * <pre>magic(6) 66 77 88 11 34 35 | 02 | 52 | file_id(32) | ts(8, big-endian) | sha256(32) | sig(64)</pre>
 *
 * A member keeps it with the file's row only when it came from the peer whose BEGIN or 01 11 of the file it holds, of
 * a member whose key this device learned live, and verifies over that BEGIN or 01 11; the bytes of a 01 11 have to
 * have the signed hash, and the bytes of a file in chunks, once they are all here, too, or the signature goes. A file
 * of v2 (02 12) gets none: its BEGIN holds a hash of its own, and the history does not serve it. Every client before
 * this drops the packet by its version and id.
 */
final class GroupFileSignature
{
    private static final String TAG = "trifa.GroupFileSig";
    static final byte NGC_PKT_FILE_SIGNATURE = 0x52;
    static final int FILE_ID_SIZE = 32;
    static final int SHA256_SIZE = 32;
    /** 144 bytes: the header, the file id, the time, the hash of the file and the signature. */
    static final int LENGTH =
            NgcHistSigParser.HEADER_SIZE + FILE_ID_SIZE + 8 + SHA256_SIZE + NgcHistSigParser.SIGNATURE_SIZE;
    static final byte[] DOMAIN = "KQ-FILESIG-1".getBytes(StandardCharsets.US_ASCII);
    /** 220 bytes. */
    static final int PREIMAGE_LENGTH = DOMAIN.length + 3 * 32 + 8 + 8 + 3 * SHA256_SIZE;
    /** The name field of a BEGIN and of a 01 11. */
    static final int NAME_FIELD = 255;
    /** The fields of a BEGIN of v1 (01 12) and of a 01 11, as both lay them out. */
    static final int AT_FILE_ID = 8;
    static final int AT_CREATED = 40;
    static final int AT_NAME = 44;
    static final int AT_SIZE = 299;
    /** A 01 11: the bytes of the file after its 299. */
    static final int SINGLE_HEADER = 299;
    /** A BEGIN of v1 before its tail. */
    static final int BEGIN_HEADER = BeginTail.BEGIN_V1_LENGTH;
    /** The most a BEGIN carries after its first 315 bytes for a member to keep a signature: 12,303 (rule 3). */
    static final int MAX_TAIL = BeginTail.HEADER + BeginTail.POSTER_MAX_BYTES;
    /**
     * A BEGIN or 01 11 waits this long for the 02 52 that its author sends right after it on the same connection, at
     * most OFFERS_MOST of them: each holds the tail of its BEGIN, up to MAX_TAIL bytes.
     */
    static final long OFFER_KEPT_MS = 2L * 60L * 1000L;
    static final int OFFERS_MOST = 256;
    private static final byte VERSION_V1 = 0x01;
    private static final byte PKT_SINGLE = 0x11;
    private static final byte PKT_BEGIN = 0x12;

    /** What a BEGIN of v1 or a 01 11 says of its file that the pre-image takes. */
    static final class Offer
    {
        final byte[] fileId;
        /** Upper case, as a row keeps it (msg_id_hash). */
        final String fileIdHex;
        /** Its {@code created}, in seconds (docs/LARGE-FILES.md section 12). */
        final long created;
        final long size;
        /** The name field up to its first zero byte, all 255 bytes when it has none. */
        final byte[] name;
        /** Every byte of a BEGIN after its first 315; none for a 01 11. */
        final byte[] tail;
        /** The hash of the bytes a 01 11 carries; null for a BEGIN, whose bytes come after it. */
        @Nullable
        final byte[] dataSha256;

        Offer(final byte[] fileId, final long created, final long size, final byte[] name, final byte[] tail,
              @Nullable final byte[] dataSha256)
        {
            this.fileId = fileId;
            this.fileIdHex = NgcHskStore.toHex(fileId).toUpperCase(Locale.ROOT);
            this.created = created;
            this.size = size;
            this.name = name;
            this.tail = tail;
            this.dataSha256 = dataSha256;
        }
    }

    /** What a reader takes of a 02 52. */
    static final class Signed
    {
        final byte[] fileId;
        final String fileIdHex;
        final long ts;
        final byte[] sha256;
        final byte[] sig;

        Signed(final byte[] fileId, final long ts, final byte[] sha256, final byte[] sig)
        {
            this.fileId = fileId;
            this.fileIdHex = NgcHskStore.toHex(fileId).toUpperCase(Locale.ROOT);
            this.ts = ts;
            this.sha256 = sha256;
            this.sig = sig;
        }
    }

    /** The rows of group files as the signature reads and writes them: the database, or a test's own. */
    interface Rows
    {
        /** The rows of members' files of the group with the file's id: of the member of senderKey, or of any. */
        List<GroupMessage> theirFiles(String groupId, @Nullable String senderKey, String fileIdHex);

        /** The row keeps a file signature and the hash of its file; 0 and nulls drop what it kept. */
        void keep(GroupMessage row, long ts, @Nullable String sha256Hex, @Nullable String sigHex,
                  @Nullable String tailSha256Hex);

        /** Where all the bytes of the row's file are, or null while some are missing. */
        @Nullable
        String completePath(GroupMessage row);

        /**
         * KHANDAQ (GRP-28, rule 5): the entry of the row, open in the list of its group, takes the row as it is now
         * and is drawn again whole: what it is drawn with before its bytes changed (its signature, its tail).
         */
        default void redraw(final GroupMessage row)
        {
        }
    }

    /** The keys the packet is signed and checked with: the profile's and toxcore's, or a test's own. */
    interface Keys
    {
        /** Our key in the group, or null when the group is not there. */
        @Nullable
        String ours(String groupId);

        /** Our history-signing key's signature of a pre-image, or null. */
        @Nullable
        byte[] sign(String groupId, byte[] preimage);

        /** Our history-signing key in the group, its public half, or null. */
        @Nullable
        byte[] oursHsk(String groupId);

        /** The history-signing key a member announced in the group, as this device learned it live, or null. */
        @Nullable
        byte[] theirs(String groupId, String memberKey);

        /** Whether sig is that key's signature of the pre-image. */
        boolean verifies(byte[] preimage, byte[] sig, byte[] hskPub);
    }

    /** The bytes of files: the store of this device, or a test's own. */
    interface Files
    {
        /** The SHA-256 of a file of ours, read from where its send reads it; null when it cannot be read. */
        @Nullable
        byte[] sha256OfOurs(GroupMessage g);

        /** Whether the file at path has the SHA-256 expected. */
        boolean hasHash(String path, byte[] expected);
    }

    private static final Rows DATABASE = new Rows()
    {
        @Override
        public List<GroupMessage> theirFiles(final String groupId, @Nullable final String senderKey,
                                             final String fileIdHex)
        {
            final List<GroupMessage> out = new ArrayList<>();
            for (final GroupMessage row : orma.selectFromGroupMessage().
                    group_identifierEq(groupId.toLowerCase(Locale.ROOT)).
                    msg_id_hashEq(fileIdHex.toUpperCase(Locale.ROOT)).
                    directionEq(0).
                    TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_FILE.value).
                    toList())
            {
                if (senderKey == null || senderKey.equalsIgnoreCase(row.tox_group_peer_pubkey))
                {
                    out.add(row);
                }
            }
            return out;
        }

        @Override
        public void keep(final GroupMessage row, final long ts, @Nullable final String sha256Hex,
                         @Nullable final String sigHex, @Nullable final String tailSha256Hex)
        {
            orma.updateGroupMessage().idEq(row.id).file_sig_ts(ts).file_sha256(sha256Hex).file_sig(sigHex).
                    file_tail_sha256(tailSha256Hex).execute();
            row.file_sig_ts = ts;
            row.file_sha256 = sha256Hex;
            row.file_sig = sigHex;
            row.file_tail_sha256 = tailSha256Hex;
        }

        @Nullable
        @Override
        public String completePath(final GroupMessage row)
        {
            return NgcGroupFileTransfer.isReceiveComplete(row.group_identifier, row.msg_id_hash)
                   ? row.filename_fullpath : null;
        }

        @Override
        public void redraw(final GroupMessage row)
        {
            // The list's own copy of the row is replaced (a change of it alone may draw its progress alone), then the
            // whole row is drawn again.
            HelperGroup.update_group_message_in_list(row);
            HelperGroup.refresh_group_file_row(row.group_identifier, row.msg_id_hash);
        }
    };

    private static final Keys NATIVE = new Keys()
    {
        @Nullable
        @Override
        public String ours(final String groupId)
        {
            final long groupNumber = HelperGroup.tox_group_by_groupid__wrapper(groupId);
            if (groupNumber < 0)
            {
                return null;
            }
            final String key = MainActivity.tox_group_self_get_public_key(groupNumber);
            return (key == null) ? null : key.toUpperCase(Locale.ROOT);
        }

        @Nullable
        @Override
        public byte[] sign(final String groupId, final byte[] preimage)
        {
            final String selfToxPub = NgcHskStore.toxPubFromToxId(MainActivity.get_my_toxid());
            if (selfToxPub == null)
            {
                return null;
            }
            final NgcHskStore.Hsk hsk = NgcHskStore.ensureKeypair(selfToxPub, groupId);
            if (hsk == null)
            {
                return null;
            }
            final byte[] sig = new byte[NgcHistSigParser.SIGNATURE_SIZE];
            return MainActivity.khandaq_ed25519_sign(preimage, preimage.length, hsk.sec, sig) == 0 ? sig : null;
        }

        @Nullable
        @Override
        public byte[] oursHsk(final String groupId)
        {
            final String selfToxPub = NgcHskStore.toxPubFromToxId(MainActivity.get_my_toxid());
            if (selfToxPub == null)
            {
                return null;
            }
            final NgcHskStore.Hsk hsk = NgcHskStore.ensureKeypair(selfToxPub, groupId);
            return (hsk == null) ? null : hsk.pub;
        }

        @Nullable
        @Override
        public byte[] theirs(final String groupId, final String memberKey)
        {
            final String row = NgcHskDirectory.rowKey(groupId, memberKey);
            if (row == null)
            {
                return null;
            }
            final NgcHskDirectory.Record known = NgcHskDirectory.decode(HelperGeneric.get_g_opts(row));
            return (known == null) ? null : known.hskPub;
        }

        @Override
        public boolean verifies(final byte[] preimage, final byte[] sig, final byte[] hskPub)
        {
            return MainActivity.khandaq_ed25519_verify(preimage, preimage.length, sig, hskPub) == 0;
        }
    };

    private static final Files STORE = new Files()
    {
        @Nullable
        @Override
        public byte[] sha256OfOurs(final GroupMessage g)
        {
            return NgcGroupFileTransfer.outgoingFileSha256(g);
        }

        @Override
        public boolean hasHash(final String path, final byte[] expected)
        {
            return LargeFileOffer.hasHash(path, expected);
        }
    };

    /** The hash of a file whose bytes all came is read off the tox thread, one file at a time. */
    private static final Executor CHECKS = Executors.newSingleThreadExecutor(r ->
    {
        final Thread t = new Thread(r, "kq-file-sig-check");
        t.setDaemon(true);
        return t;
    });

    private static final Object LOCK = new Object();
    private static Rows rows = DATABASE;
    private static Keys keys = NATIVE;
    private static Files files = STORE;
    private static Executor checks = CHECKS;

    /** A BEGIN or 01 11 that came, and when. */
    private static final class Came
    {
        final Offer offer;
        final long atMs;

        Came(final Offer offer, final long atMs)
        {
            this.offer = offer;
            this.atMs = atMs;
        }
    }

    /**
     * The BEGINs and 01 11s that came, by group, file id and the key of the peer they came from, the oldest first: a
     * 02 52 finds only the one of its own peer, and a BEGIN of the same id from another peer takes nothing away.
     */
    private static final LinkedHashMap<String, Came> OFFERS = new LinkedHashMap<>();

    private GroupFileSignature()
    {
    }

    static void useForTest(@Nullable final Rows testRows, @Nullable final Keys testKeys,
                           @Nullable final Files testFiles, @Nullable final Executor testChecks)
    {
        synchronized (LOCK)
        {
            rows = (testRows != null) ? testRows : DATABASE;
            keys = (testKeys != null) ? testKeys : NATIVE;
            files = (testFiles != null) ? testFiles : STORE;
            checks = (testChecks != null) ? testChecks : CHECKS;
            OFFERS.clear();
        }
    }

    // =============================================================================================
    // The pre-image and the packet (rules 1 and 2)
    // =============================================================================================

    /** The 220 bytes the author signs, or null when a field has the wrong size. */
    @Nullable
    static byte[] preimage(@Nullable final byte[] groupId, @Nullable final byte[] authorPub,
                           @Nullable final byte[] fileId, final long ts, final long size,
                           @Nullable final byte[] fileSha256, @Nullable final byte[] name,
                           @Nullable final byte[] tail)
    {
        if (tail == null || tail.length > MAX_TAIL)
        {
            return null;
        }
        return preimageOfTailHash(groupId, authorPub, fileId, ts, size, fileSha256, name,
                                  NgcHistSig.sha256Public(tail));
    }

    /**
     * The same from the hash of the tail, as a record (02 53) carries it: a record that withholds its tail, and the row
     * of a file whose tail is no longer kept.
     */
    @Nullable
    static byte[] preimageOfTailHash(@Nullable final byte[] groupId, @Nullable final byte[] authorPub,
                                     @Nullable final byte[] fileId, final long ts, final long size,
                                     @Nullable final byte[] fileSha256, @Nullable final byte[] name,
                                     @Nullable final byte[] tailSha256)
    {
        if (groupId == null || groupId.length != NgcHistSig.GROUP_ID_SIZE || authorPub == null
            || authorPub.length != NgcHistSig.PUBKEY_SIZE || fileId == null || fileId.length != FILE_ID_SIZE
            || fileSha256 == null || fileSha256.length != SHA256_SIZE || name == null || name.length > NAME_FIELD
            || tailSha256 == null || tailSha256.length != SHA256_SIZE)
        {
            return null;
        }
        final byte[] nameHash = NgcHistSig.sha256Public(name);
        if (nameHash == null)
        {
            return null;
        }
        final ByteBuffer b = ByteBuffer.allocate(PREIMAGE_LENGTH);
        b.put(DOMAIN).put(groupId).put(authorPub).put(fileId).putLong(ts).putLong(size).put(fileSha256);
        b.put(nameHash).put(tailSha256);
        return b.array();
    }

    /** The packet, or null when a field has the wrong size: never a short one. */
    @Nullable
    static byte[] packet(@Nullable final byte[] fileId, final long ts, @Nullable final byte[] fileSha256,
                         @Nullable final byte[] sig)
    {
        if (fileId == null || fileId.length != FILE_ID_SIZE || fileSha256 == null
            || fileSha256.length != SHA256_SIZE || sig == null || sig.length != NgcHistSigParser.SIGNATURE_SIZE)
        {
            return null;
        }
        final ByteBuffer b = ByteBuffer.allocate(LENGTH);
        b.put(NgcHistSigParser.MAGIC).put(NgcHistSigParser.VERSION_SIGNED).put(NGC_PKT_FILE_SIGNATURE);
        b.put(fileId).putLong(ts).put(fileSha256).put(sig);
        return b.array();
    }

    /** Whether a packet of a group is a file signature (02 52), of the right length or not: it goes nowhere else. */
    static boolean isFileSignature(@Nullable final byte[] data, final long length)
    {
        return length <= Integer.MAX_VALUE
               && NgcHistSigParser.isSignedPacket(data, (int) length, NGC_PKT_FILE_SIGNATURE);
    }

    /** The packet as a reader takes it, or null to drop it without a word: it has no variable part. */
    @Nullable
    static Signed read(@Nullable final byte[] data, final int length)
    {
        if (length != LENGTH || !NgcHistSigParser.isSignedPacket(data, length, NGC_PKT_FILE_SIGNATURE))
        {
            return null;
        }
        final int idAt = NgcHistSigParser.HEADER_SIZE;
        final int tsAt = idAt + FILE_ID_SIZE;
        final int shaAt = tsAt + 8;
        final int sigAt = shaAt + SHA256_SIZE;
        return new Signed(Arrays.copyOfRange(data, idAt, tsAt), ByteBuffer.wrap(data, tsAt, 8).getLong(),
                          Arrays.copyOfRange(data, shaAt, sigAt), Arrays.copyOfRange(data, sigAt, LENGTH));
    }

    /** What a BEGIN of v1 says for the pre-image; null for another packet, or a tail over MAX_TAIL (rule 3). */
    @Nullable
    static Offer ofBegin(@Nullable final byte[] data, final int length)
    {
        if (data == null || length < BEGIN_HEADER || length > data.length || !isOurV1(data, PKT_BEGIN)
            || length - BEGIN_HEADER > MAX_TAIL)
        {
            return null;
        }
        return new Offer(Arrays.copyOfRange(data, AT_FILE_ID, AT_CREATED), u32(data, AT_CREATED),
                         ByteBuffer.wrap(data, AT_SIZE, 8).getLong(), name(data),
                         Arrays.copyOfRange(data, BEGIN_HEADER, length), null);
    }

    /** What a 01 11 says for the pre-image, the hash of its bytes with it; null for another packet. */
    @Nullable
    static Offer ofSingle(@Nullable final byte[] data, final int length)
    {
        if (data == null || length <= SINGLE_HEADER || length > data.length || !isOurV1(data, PKT_SINGLE))
        {
            return null;
        }
        final byte[] bytes = Arrays.copyOfRange(data, SINGLE_HEADER, length);
        return new Offer(Arrays.copyOfRange(data, AT_FILE_ID, AT_CREATED), u32(data, AT_CREATED), bytes.length,
                         name(data), new byte[0], NgcHistSig.sha256Public(bytes));
    }

    // =============================================================================================
    // Ours (rule 2)
    // =============================================================================================

    /**
     * The 02 52 of a file of ours of v1 whose BEGIN is {@code begin}, to go right after each BEGIN of this send; null
     * for a file of v2, or when the file or the key cannot be read. Hashes the file once: its row keeps the hash, and
     * the signature and the tail its BEGIN carries, for the records of the file (rule 4). On the thread of the send.
     */
    @Nullable
    static byte[] forOurBegin(@Nullable final GroupMessage g, @Nullable final byte[] begin)
    {
        if (g == null || begin == null)
        {
            return null;
        }
        final Offer offer = ofBegin(begin, begin.length);
        if (offer == null)
        {
            return null;
        }
        final Files f;
        synchronized (LOCK)
        {
            f = files;
        }
        byte[] sha256 = NgcHskStore.fromHex(g.file_sha256);
        if (sha256 == null || sha256.length != SHA256_SIZE)
        {
            sha256 = f.sha256OfOurs(g);
        }
        return forOurs(g, offer, sha256);
    }

    /** The 02 52 of a file of ours sent whole in {@code single} (01 11), to go right after it; null when none. */
    @Nullable
    static byte[] forOurSingle(@Nullable final GroupMessage g, @Nullable final byte[] single)
    {
        if (g == null || single == null)
        {
            return null;
        }
        final Offer offer = ofSingle(single, single.length);
        return (offer == null) ? null : forOurs(g, offer, offer.dataSha256);
    }

    @Nullable
    private static byte[] forOurs(final GroupMessage g, final Offer offer, @Nullable final byte[] sha256)
    {
        try
        {
            if (g.direction != 1 || g.group_identifier == null || sha256 == null || sha256.length != SHA256_SIZE
                || !offer.fileIdHex.equalsIgnoreCase(String.valueOf(g.msg_id_hash)))
            {
                return null;
            }
            final Rows r;
            final Keys k;
            synchronized (LOCK)
            {
                r = rows;
                k = keys;
            }
            final byte[] preimage = preimage(NgcHskStore.fromHex(g.group_identifier),
                                             NgcHskStore.fromHex(k.ours(g.group_identifier)), offer.fileId,
                                             offer.created, offer.size, sha256, offer.name, offer.tail);
            if (preimage == null)
            {
                return null;
            }
            final byte[] sig = k.sign(g.group_identifier, preimage);
            final byte[] p = packet(offer.fileId, offer.created, sha256, sig);
            if (p == null)
            {
                return null;
            }
            final String shaHex = NgcHskStore.toHex(sha256);
            final String tailHex = NgcHskStore.toHex(NgcHistSig.sha256Public(offer.tail));
            final String sigHex = NgcHskStore.toHex(sig);
            if (g.file_sig_ts != offer.created || !shaHex.equals(g.file_sha256) || !sigHex.equals(g.file_sig)
                || !tailHex.equals(g.file_tail_sha256))
            {
                r.keep(g, offer.created, shaHex, sigHex, tailHex);
            }
            GroupFileTails.keep(g.group_identifier, offer.fileIdHex, offer.tail, System.currentTimeMillis());
            return p;
        }
        catch (Exception e)
        {
            Log.i(TAG, "forOurs:EE:" + e.getMessage());
            return null;
        }
    }

    /** Our 02 52 to one member, right after the BEGIN that went to that member alone. */
    static void toMember(final long groupNumber, final long peerId, @Nullable final byte[] signature)
    {
        if (signature == null)
        {
            return;
        }
        try
        {
            MainActivity.tox_group_send_custom_private_packet(groupNumber, peerId, 1, signature, signature.length);
        }
        catch (Throwable e)
        {
            Log.i(TAG, "toMember:EE:" + e.getMessage());
        }
    }

    /** Our 02 52 to the group, right after the 01 11 that went to the group. */
    static void toGroup(final long groupNumber, @Nullable final byte[] signature)
    {
        if (signature == null)
        {
            return;
        }
        try
        {
            MainActivity.tox_group_send_custom_packet(groupNumber, 1, signature, signature.length);
        }
        catch (Throwable e)
        {
            Log.i(TAG, "toGroup:EE:" + e.getMessage());
        }
    }

    // =============================================================================================
    // Theirs (rule 3)
    // =============================================================================================

    /** A BEGIN of v1 or a 01 11 of a member's file came from the peer of {@code fromKey}: its 02 52 follows. */
    static void onOffer(@Nullable final String groupId, @Nullable final String fromKey, @Nullable final Offer offer,
                        final long nowMs)
    {
        if (groupId == null || groupId.isEmpty() || fromKey == null || fromKey.isEmpty() || offer == null)
        {
            return;
        }
        synchronized (LOCK)
        {
            forget(nowMs);
            final String key = offerKey(groupId, offer.fileIdHex, fromKey);
            OFFERS.remove(key);
            while (OFFERS.size() >= OFFERS_MOST)
            {
                final Iterator<String> oldest = OFFERS.keySet().iterator();
                oldest.next();
                oldest.remove();
            }
            OFFERS.put(key, new Came(offer, nowMs));
        }
        // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 5): whoever sends it and whether or not
        // the file comes, a BEGIN with the signed tail gives it to a row whose record withheld it.
        keepTailOfBegin(groupId, offer);
    }

    /**
     * Each member's row of the offer's file here that keeps a signed hash of a tail keeps the offer's tail when it
     * has that hash and the row keeps no such tail yet (GroupFileTailBook.keepUnlessKept), and is drawn again with it;
     * any other tail changes nothing.
     */
    private static void keepTailOfBegin(final String groupId, final Offer offer)
    {
        if (offer.tail.length == 0)
        {
            return;
        }
        final Rows r;
        synchronized (LOCK)
        {
            r = rows;
        }
        try
        {
            for (final GroupMessage row : r.theirFiles(groupId, null, offer.fileIdHex))
            {
                // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 36): a row of a file that the group's moderation keeps
                // out takes nothing of it, its tail neither.
                if (GroupModeration.takesBytes(row) && GroupFileTailBook.keepUnlessKept(row, offer.tail))
                {
                    r.redraw(row);
                }
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "keepTailOfBegin:EE:" + e.getMessage());
        }
    }

    /**
     * KHANDAQ (GRP-28, rule 5): the tail of the BEGIN of the file of {@code size} bytes that came last from the peer of
     * {@code fromKey}, as kept for its 02 52 (at most OFFER_KEPT_MS); null when none is kept.
     */
    @Nullable
    static byte[] tailOfBegin(@Nullable final String groupId, @Nullable final String fileIdHex,
                              @Nullable final String fromKey, final long size, final long nowMs)
    {
        if (groupId == null || fileIdHex == null || fromKey == null)
        {
            return null;
        }
        synchronized (LOCK)
        {
            forget(nowMs);
            final Came came = OFFERS.get(offerKey(groupId, fileIdHex, fromKey));
            // A 01 11 carries no tail: it says the hash of its bytes instead.
            return (came == null || came.offer.dataSha256 != null || came.offer.size != size) ? null
                                                                                            : came.offer.tail.clone();
        }
    }

    /** The packet callbacks of a group, both: a file signature from a member. */
    static void onPacket(final long groupNumber, final long peerId, final byte[] data, final long length)
    {
        try
        {
            if (length != LENGTH)
            {
                return;
            }
            final Signed signed = read(data, LENGTH);
            if (signed == null)
            {
                return;
            }
            take(HelperGroup.tox_group_by_groupnum__wrapper(groupNumber),
                 HelperGroup.tox_group_peer_get_public_key__wrapper(groupNumber, peerId), signed,
                 System.currentTimeMillis());
        }
        catch (Exception e)
        {
            Log.i(TAG, "onPacket:EE:" + e.getMessage());
        }
    }

    /**
     * A file signature from fromKey, the member toxcore names: kept with that member's row of the file when the BEGIN
     * or 01 11 of the file came from the same peer, this device knows the member's key, the signature verifies over
     * them, and the bytes of a 01 11 have the signed hash. Otherwise nothing is kept, and nothing is said.
     */
    static void take(@Nullable final String groupId, @Nullable final String fromKey, @Nullable final Signed signed,
                     final long nowMs)
    {
        if (groupId == null || groupId.isEmpty() || fromKey == null || fromKey.isEmpty() || signed == null)
        {
            return;
        }
        final Came came;
        final Rows r;
        final Keys k;
        synchronized (LOCK)
        {
            forget(nowMs);
            came = OFFERS.get(offerKey(groupId, signed.fileIdHex, fromKey));
            r = rows;
            k = keys;
        }
        if (came == null)
        {
            return;
        }
        final Offer offer = came.offer;
        if (offer.dataSha256 != null && !Arrays.equals(offer.dataSha256, signed.sha256))
        {
            return;
        }
        final byte[] hsk = k.theirs(groupId, fromKey);
        if (hsk == null)
        {
            return;
        }
        final byte[] preimage = preimage(NgcHskStore.fromHex(groupId), NgcHskStore.fromHex(fromKey), offer.fileId,
                                         signed.ts, offer.size, signed.sha256, offer.name, offer.tail);
        if (preimage == null || !k.verifies(preimage, signed.sig, hsk))
        {
            return;
        }
        final String shaHex = NgcHskStore.toHex(signed.sha256);
        final String sigHex = NgcHskStore.toHex(signed.sig);
        final String tailHex = NgcHskStore.toHex(NgcHistSig.sha256Public(offer.tail));
        boolean kept = false;
        for (final GroupMessage row : r.theirFiles(groupId, fromKey, offer.fileIdHex))
        {
            if (row.file_sig_ts == signed.ts && shaHex.equals(row.file_sha256) && sigHex.equals(row.file_sig)
                && tailHex.equals(row.file_tail_sha256))
            {
                // Kept already (a BEGIN again, to a member that came back): its bytes were checked then or once they
                // all came, and are not read again.
                continue;
            }
            r.keep(row, signed.ts, shaHex, sigHex, tailHex);
            // KHANDAQ (GRP-28, rule 5): the tail of its BEGIN with it, drawn as long as the row lives and from now on
            // only with a tail of that hash: the list's row takes the signature too.
            GroupFileTailBook.keep(row, offer.tail);
            r.redraw(row);
            kept = true;
            if (offer.dataSha256 == null)
            {
                // The bytes of a file in chunks came before its signature (a BEGIN again, of a file that is here).
                final String path = r.completePath(row);
                if (path != null)
                {
                    check(row, path, signed.sha256);
                }
            }
        }
        if (kept)
        {
            GroupFileTails.keep(groupId, offer.fileIdHex, offer.tail, nowMs);
        }
    }

    /**
     * All the bytes of a member's file in chunks came (NgcGroupFileTransfer.completeReceive): when its row keeps a
     * signature, the file is hashed, and a hash other than the signed one drops the signature. The file stays as it
     * is, the author's, as it came from the author's peer.
     */
    static void afterComplete(@Nullable final String groupId, @Nullable final String fileIdHex,
                              @Nullable final String path)
    {
        if (groupId == null || fileIdHex == null || path == null || path.isEmpty())
        {
            return;
        }
        try
        {
            final Rows r;
            synchronized (LOCK)
            {
                r = rows;
            }
            for (final GroupMessage row : r.theirFiles(groupId, null, fileIdHex))
            {
                // Only the row these bytes are the file of (handle_incoming_group_file_complete gave it their path).
                final byte[] expected = NgcHskStore.fromHex(row.file_sha256);
                if (row.file_sig != null && path.equals(row.filename_fullpath) && expected != null
                    && expected.length == SHA256_SIZE)
                {
                    check(row, path, expected);
                }
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "afterComplete:EE:" + e.getMessage());
        }
    }

    /**
     * Whether the signature a file row keeps verifies over the row and {@code name}, with the key of its author: ours,
     * or the one this device learned live of the member. A record carries only a signature that does (rule 4): every
     * member that knows the author's key drops a record whose signature does not, and the name a row keeps can differ
     * from the bytes signed (a name cut at 255 bytes, or read with a byte that is not UTF-8).
     */
    static boolean verifiesRow(@Nullable final String groupId, @Nullable final GroupMessage row,
                               @Nullable final byte[] name)
    {
        try
        {
            if (groupId == null || row == null || row.file_sig == null || name == null)
            {
                return false;
            }
            final Keys k;
            synchronized (LOCK)
            {
                k = keys;
            }
            final byte[] hsk = (row.direction == 1) ? k.oursHsk(groupId) : k.theirs(groupId, row.tox_group_peer_pubkey);
            final byte[] sig = NgcHskStore.fromHex(row.file_sig);
            if (hsk == null || sig == null || sig.length != NgcHistSigParser.SIGNATURE_SIZE)
            {
                return false;
            }
            final byte[] preimage = preimageOfTailHash(NgcHskStore.fromHex(groupId),
                                                       NgcHskStore.fromHex(row.tox_group_peer_pubkey),
                                                       NgcHskStore.fromHex(row.msg_id_hash), row.file_sig_ts,
                                                       row.filesize, NgcHskStore.fromHex(row.file_sha256), name,
                                                       NgcHskStore.fromHex(row.file_tail_sha256));
            return preimage != null && k.verifies(preimage, sig, hsk);
        }
        catch (Exception e)
        {
            Log.i(TAG, "verifiesRow:EE:" + e.getMessage());
            return false;
        }
    }

    /** A record (02 53) nobody signed, or signed by a member whose key this device does not know. */
    static final int RECORD_NOT_PROVED = 0;
    /** A record its author's signature proves. */
    static final int RECORD_PROVED = 1;
    /** A record whose signature does not verify with the key of its author this device knows: it is dropped. */
    static final int RECORD_FORGED = 2;

    /**
     * What a record of a file (02 53) proves of its author (rule 5; section 4.4 rule 2): a signed record of a member
     * whose key this device learned live has to verify over its own fields, or it is forged.
     */
    static int recordProof(@Nullable final String groupId, @Nullable final GroupFileRecord.Record r)
    {
        try
        {
            if (groupId == null || r == null || !r.signed() || r.sha256 == null || r.sig == null)
            {
                return RECORD_NOT_PROVED;
            }
            final Keys k;
            synchronized (LOCK)
            {
                k = keys;
            }
            final byte[] hsk = k.theirs(groupId, r.authorHex);
            if (hsk == null)
            {
                return RECORD_NOT_PROVED;
            }
            final byte[] preimage = preimageOfTailHash(NgcHskStore.fromHex(groupId), r.authorPub, r.fileId, r.ts,
                                                       r.size, r.sha256, r.name, r.tailSha256);
            return (preimage != null && k.verifies(preimage, r.sig, hsk)) ? RECORD_PROVED : RECORD_FORGED;
        }
        catch (Exception e)
        {
            Log.i(TAG, "recordProof:EE:" + e.getMessage());
            return RECORD_FORGED;
        }
    }

    /** How many BEGINs and 01 11s wait for their signature. */
    static int offers()
    {
        synchronized (LOCK)
        {
            return OFFERS.size();
        }
    }

    private static void check(final GroupMessage row, final String path, final byte[] expected)
    {
        final Rows r;
        final Files f;
        final Executor e;
        synchronized (LOCK)
        {
            r = rows;
            f = files;
            e = checks;
        }
        try
        {
            e.execute(() ->
            {
                if (!f.hasHash(path, expected))
                {
                    Log.i(TAG, "check:the bytes do not have the signed hash, signature dropped msg="
                               + shortId(row.msg_id_hash));
                    r.keep(row, 0L, null, null, null);
                    GroupFileTails.forget(row.group_identifier, row.msg_id_hash);
                    GroupFileTailBook.forget(row);
                }
                else
                {
                    // KHANDAQ (task 41, section 12 rule 7): checked in this run, as a member that holds it serves it.
                    GroupFileHolderServe.checked(row);
                }
            });
        }
        catch (RuntimeException ex)
        {
            Log.i(TAG, "check:not queued:" + ex.getMessage());
        }
    }

    /**
     * KHANDAQ (task 41, section 12 rule 5): a job that reads the bytes of a file, run off the tox thread one file at a
     * time with the checks of signatures (GroupFileRecordClient: a record that names a row whose bytes are here). False
     * when it could not be queued.
     */
    static boolean offTheToxThread(final Runnable job)
    {
        final Executor e;
        synchronized (LOCK)
        {
            e = checks;
        }
        try
        {
            e.execute(job);
            return true;
        }
        catch (RuntimeException ex)
        {
            Log.i(TAG, "offTheToxThread:not queued:" + ex.getMessage());
            return false;
        }
    }

    private static String shortId(@Nullable final String id)
    {
        return (id == null) ? "-" : id.substring(0, Math.min(8, id.length()));
    }

    private static String offerKey(final String groupId, final String fileIdHex, final String fromKey)
    {
        return groupId.toLowerCase(Locale.ROOT) + "|" + fileIdHex.toUpperCase(Locale.ROOT) + "|"
               + fromKey.toUpperCase(Locale.ROOT);
    }

    /**
     * Offers that came more than OFFER_KEPT_MS ago go, and so do those more than that "after now": the clock was set
     * back since. Under LOCK; at most OFFERS_MOST to look at.
     */
    private static void forget(final long nowMs)
    {
        OFFERS.values().removeIf(came -> Math.abs(nowMs - came.atMs) > OFFER_KEPT_MS);
    }

    private static boolean isOurV1(final byte[] data, final byte pkt)
    {
        for (int i = 0; i < NgcHistSigParser.MAGIC.length; i++)
        {
            if (data[i] != NgcHistSigParser.MAGIC[i])
            {
                return false;
            }
        }
        return data[6] == VERSION_V1 && data[7] == pkt;
    }

    private static long u32(final byte[] data, final int at)
    {
        return ByteBuffer.wrap(data, at, 4).getInt() & 0xFFFFFFFFL;
    }

    /** The name field up to its first zero byte, all of it when it has none. */
    private static byte[] name(final byte[] data)
    {
        int end = AT_NAME;
        while (end < AT_NAME + NAME_FIELD && data[end] != 0)
        {
            end++;
        }
        return Arrays.copyOfRange(data, AT_NAME, end);
    }
}
