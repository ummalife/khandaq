package com.zoffcc.applications.trifa;

import android.util.Log;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.3): the map of a whole, the packet {@code 02 6E}. A message of a text
 * to a group that holds more than one message of the group goes as its parts (7.2), and right before the first of them
 * its author sends the group this map, lossless: how many parts it goes as, the bytes of each, the SHA-256 of them put
 * together, and the author's signature over that, by its history-signing key of the group (the key of {@code 02 51}
 * and {@code 02 02}). A member of this version puts the parts together into one message by it (7.4); every client
 * before this drops it by its version and id (DESIGN-ngc-signed-history-sync.md section 5).
 *
 * <pre>magic(6) 66 77 88 11 34 35 | 02 | 6E | flags 0 | N, 2 to 16 | N x u16 big-endian, the bytes of each part |
 * sha256(32) of the parts put together | sig(64)</pre>
 *
 * 106 + 2N bytes. {@code sig} is Ed25519 over "KQ-WHOLE-1" || group_id(32) || author_pub(32) || the bytes 8 to 41 + 2N
 * of the map. The bytes of a part are those toxcore takes for its words (GroupTextBytes, UTF-8), without the block of a
 * topic (docs/DESIGN-group-topics.md 12.2). tools/long-texts/build_long_text_vectors.py (whole_map, read_map) is the
 * same packet; LongTextVectorsTest holds the two together (mapWrites, mapReads).
 */
final class GroupWholeMap
{
    private static final String TAG = "trifa.GroupWholeMap";
    static final byte NGC_PKT_WHOLE = 0x6E;
    /** A map names 2 to 16 parts: a message of its own needs none. */
    static final int COUNT_MIN = 2;
    static final int COUNT_MAX = 16;
    /** A part holds at most one message of the group. */
    static final int PART_BYTES_MAX = AirGroupModel.COMPOSE_LIMIT_BYTES;
    /** The parts hold at most this many bytes in all: 4096 units of three bytes each and a head of 1372. */
    static final int WHOLE_BYTES_MAX = 13_660;
    static final int SHA256_SIZE = 32;
    private static final int KEY_SIZE = 32;
    /** The flags, the count, then the lengths: the header and two bytes. */
    private static final int LENGTHS_AT = NgcHistSigParser.HEADER_SIZE + 2;
    private static final byte[] DOMAIN = "KQ-WHOLE-1".getBytes(StandardCharsets.US_ASCII);

    /** What a member takes of a map (rule 1): the bytes of each part, their hash, and what its author signed. */
    static final class Read
    {
        final int[] lengths;
        final byte[] sha;
        /** The bytes 8 to 41 + 2N of the map. */
        final byte[] signed;
        final byte[] sig;

        Read(final int[] lengths, final byte[] sha, final byte[] signed, final byte[] sig)
        {
            this.lengths = lengths;
            this.sha = sha;
            this.signed = signed;
            this.sig = sig;
        }
    }

    private static final Object LOCK = new Object();
    private static GroupLiveSignature.Keys keys = GroupLiveSignature.NATIVE;
    private static GroupLiveSignature.Sender sender = GroupLiveSignature.TOXCORE;

    private GroupWholeMap()
    {
    }

    /** A test's keys and its way to the group, or the app's again with null. */
    static void useForTest(@Nullable final GroupLiveSignature.Keys testKeys,
                           @Nullable final GroupLiveSignature.Sender testSender)
    {
        synchronized (LOCK)
        {
            keys = (testKeys != null) ? testKeys : GroupLiveSignature.NATIVE;
            sender = (testSender != null) ? testSender : GroupLiveSignature.TOXCORE;
        }
    }

    /** The length of a map of count parts. */
    static int length(final int count)
    {
        return LENGTHS_AT + 2 * count + SHA256_SIZE + NgcHistSigParser.SIGNATURE_SIZE;
    }

    /**
     * What the map of these parts says and its author signs after the group and its key, the bytes 8 to 41 + 2N: the
     * flags, the count, the bytes of each part and the SHA-256 of them put together. Null for parts no map names: fewer
     * than 2 or more than 16, one of no bytes or of more than a message of the group, more than WHOLE_BYTES_MAX in all.
     */
    @Nullable
    static byte[] signed(@Nullable final List<byte[]> parts)
    {
        if (parts == null || parts.size() < COUNT_MIN || parts.size() > COUNT_MAX)
        {
            return null;
        }
        int all = 0;
        for (final byte[] part : parts)
        {
            if (part == null || part.length < 1 || part.length > PART_BYTES_MAX)
            {
                return null;
            }
            all += part.length;
        }
        if (all > WHOLE_BYTES_MAX)
        {
            return null;
        }
        final MessageDigest sha = sha256();
        if (sha == null)
        {
            return null;
        }
        final ByteBuffer b = ByteBuffer.allocate(2 + 2 * parts.size() + SHA256_SIZE);
        b.put((byte) 0).put((byte) parts.size());
        for (final byte[] part : parts)
        {
            b.putShort((short) part.length);
            sha.update(part);
        }
        b.put(sha.digest());
        return b.array();
    }

    /** What the author signs: the domain, the group's chat id, the author's key in the group and the signed bytes. */
    @Nullable
    static byte[] preimage(@Nullable final byte[] groupId, @Nullable final byte[] authorKey,
                           @Nullable final byte[] signed)
    {
        if (groupId == null || groupId.length != KEY_SIZE || authorKey == null || authorKey.length != KEY_SIZE
            || signed == null)
        {
            return null;
        }
        return ByteBuffer.allocate(DOMAIN.length + 2 * KEY_SIZE + signed.length).put(DOMAIN).put(groupId)
                         .put(authorKey).put(signed).array();
    }

    /** The map of the signed bytes and their signature, or null when either has the wrong size. */
    @Nullable
    static byte[] packet(@Nullable final byte[] signed, @Nullable final byte[] sig)
    {
        if (signed == null || signed.length < 2 || sig == null || sig.length != NgcHistSigParser.SIGNATURE_SIZE)
        {
            return null;
        }
        final int count = signed[1] & 0xFF;
        if (signed.length != 2 + 2 * count + SHA256_SIZE)
        {
            return null;
        }
        return ByteBuffer.allocate(length(count)).put(NgcHistSigParser.MAGIC).put(NgcHistSigParser.VERSION_SIGNED)
                         .put(NGC_PKT_WHOLE).put(signed).put(sig).array();
    }

    /** Whether a packet of a group is a map (02 6E), of the right form or not: it goes nowhere else. */
    static boolean isWholeMap(@Nullable final byte[] data, final long length)
    {
        return length <= Integer.MAX_VALUE && NgcHistSigParser.isSignedPacket(data, (int) length, NGC_PKT_WHOLE);
    }

    /**
     * The map as a member takes it (rule 1), or null to drop it: not of 106 + 2N bytes, with a flag, with a count below
     * 2 or above 16, with a part of no bytes or of more than a message of the group, with parts of more than
     * WHOLE_BYTES_MAX bytes in all.
     */
    @Nullable
    static Read read(@Nullable final byte[] data, final int length)
    {
        if (!NgcHistSigParser.isSignedPacket(data, length, NGC_PKT_WHOLE) || length < LENGTHS_AT)
        {
            return null;
        }
        final int flags = data[NgcHistSigParser.HEADER_SIZE] & 0xFF;
        final int count = data[NgcHistSigParser.HEADER_SIZE + 1] & 0xFF;
        if (flags != 0 || count < COUNT_MIN || count > COUNT_MAX || length != length(count))
        {
            return null;
        }
        final int[] lengths = new int[count];
        int all = 0;
        for (int i = 0; i < count; i++)
        {
            lengths[i] = ((data[LENGTHS_AT + 2 * i] & 0xFF) << 8) | (data[LENGTHS_AT + 2 * i + 1] & 0xFF);
            if (lengths[i] < 1 || lengths[i] > PART_BYTES_MAX)
            {
                return null;
            }
            all += lengths[i];
        }
        if (all > WHOLE_BYTES_MAX)
        {
            return null;
        }
        final int shaAt = LENGTHS_AT + 2 * count;
        final int sigAt = shaAt + SHA256_SIZE;
        return new Read(lengths, Arrays.copyOfRange(data, shaAt, sigAt),
                        Arrays.copyOfRange(data, NgcHistSigParser.HEADER_SIZE, sigAt),
                        Arrays.copyOfRange(data, sigAt, length));
    }

    /** Whether the author whose history-signing key is hsk signed the map in the group (rule 2). */
    static boolean verifies(@Nullable final byte[] groupId, @Nullable final byte[] authorKey,
                            @Nullable final Read map, @Nullable final byte[] hsk)
    {
        if (map == null || hsk == null)
        {
            return false;
        }
        final byte[] preimage = preimage(groupId, authorKey, map.signed);
        if (preimage == null)
        {
            return false;
        }
        final GroupLiveSignature.Keys k;
        synchronized (LOCK)
        {
            k = keys;
        }
        return k.verifies(preimage, map.sig, hsk);
    }

    /**
     * Rule 2: whether a map of member, its author, is taken in the group. It is dropped when the author's
     * history-signing key is known here and the signature does not verify with it; a map whose author's key is not
     * known yet is taken unchecked: the group's connection says who sent it, as it says who sent a text
     * (GroupWholeReceiver).
     */
    static boolean admits(@Nullable final String groupId, @Nullable final String member, @Nullable final Read map)
    {
        if (groupId == null || member == null || map == null)
        {
            return false;
        }
        final GroupLiveSignature.Keys k;
        synchronized (LOCK)
        {
            k = keys;
        }
        final byte[] hsk = k.theirs(groupId, member);
        return hsk == null || verifies(NgcHskStore.fromHex(groupId), NgcHskStore.fromHex(member), map, hsk);
    }

    /**
     * KHANDAQ (docs/LONG-TEXTS.md 7.5): whether a map of the history, of author, is taken in the group: only when the
     * author's history-signing key is known here and the signature verifies with it. The member that served it is
     * not its author, so nothing else says who wrote it (GroupWholeRelayed).
     */
    static boolean admitsRelayed(@Nullable final String groupId, @Nullable final String author,
                                 @Nullable final Read map)
    {
        if (groupId == null || author == null || map == null)
        {
            return false;
        }
        final GroupLiveSignature.Keys k;
        synchronized (LOCK)
        {
            k = keys;
        }
        final byte[] hsk = k.theirs(groupId, author);
        return hsk != null && verifies(NgcHskStore.fromHex(groupId), NgcHskStore.fromHex(author), map, hsk);
    }

    /**
     * Our map of the parts of one message to the group, signed: right before toxcore takes the first of them
     * (GroupWholeSend). False when it did not go: no key of ours in the group, no signature, parts no map names, or
     * toxcore refused the packet. The parts go all the same, and a member shows them as messages of their own.
     */
    static boolean send(@Nullable final String groupId, @Nullable final List<String> parts)
    {
        return sent(groupId, parts) != null;
    }

    /**
     * As send, the map itself as it went to the group, which the book of the wholes keeps of a whole of ours
     * (GroupWholeBook, docs/LONG-TEXTS.md 7.9); null when it did not go.
     */
    @Nullable
    static byte[] sent(@Nullable final String groupId, @Nullable final List<String> parts)
    {
        try
        {
            if (groupId == null || parts == null)
            {
                return null;
            }
            final List<byte[]> bytes = new ArrayList<>(parts.size());
            for (final String part : parts)
            {
                bytes.add(GroupTextBytes.of(part));
            }
            final byte[] signed = signed(bytes);
            if (signed == null)
            {
                return null;
            }
            final GroupLiveSignature.Keys k;
            final GroupLiveSignature.Sender s;
            synchronized (LOCK)
            {
                k = keys;
                s = sender;
            }
            final byte[] preimage = preimage(NgcHskStore.fromHex(groupId), NgcHskStore.fromHex(k.ours(groupId)),
                                             signed);
            if (preimage == null)
            {
                return null;
            }
            final byte[] p = packet(signed, k.sign(groupId, preimage));
            return (p != null && s.toGroup(groupId, p)) ? p : null;
        }
        catch (Exception e)
        {
            Log.i(TAG, "send:EE:" + e.getMessage());
            return null;
        }
    }

    @Nullable
    private static MessageDigest sha256()
    {
        try
        {
            return MessageDigest.getInstance("SHA-256");
        }
        catch (Exception e)
        {
            return null;
        }
    }
}
