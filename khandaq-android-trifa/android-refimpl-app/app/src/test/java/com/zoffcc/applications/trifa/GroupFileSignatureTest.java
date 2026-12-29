package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 41, DESIGN-ngc-signed-history-sync.md section 12, rules 1 to 3 and 11): the author's signature of a
 * group file, 02 52. Its pre-image and its packet are those of the shared vectors (ngc_histsync_vectors.py, file-*),
 * made here of what a BEGIN of v1 or a 01 11 carries. It is signed and checked with the JDK's Ed25519, as libsodium
 * does in the app: our file goes with it after each BEGIN or 01 11, and a member keeps it only from the peer whose
 * BEGIN or 01 11 of the file it holds, with a key this device knows, over what that BEGIN or 01 11 said; the bytes
 * have to have the signed hash, or it goes.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GroupFileSignatureTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    static final String GROUP = "5d3b7e7f4a1c2b9e8d0f6a5c4b3a29181716151413121110a0b0c0d0e0f00102";
    static final String AUTHOR = "A1".repeat(32);
    static final String OTHER = "B2".repeat(32);
    static final String SELF = "0E".repeat(32);
    /** The DER of an X.509 Ed25519 public key, before its 32 bytes (RFC 8410). */
    private static final byte[] X509_PREFIX = {0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00};
    private static final long NOW = 1_766_400_100_000L;

    // ---- the inputs of ngc_histsync_vectors.py ----
    static final byte[] GROUP_A = range(0, 32);
    private static final byte[] GROUP_B = filled(32, 0xff);
    static final byte[] AUTHOR_A = filled(32, 0xaa);
    private static final byte[] AUTHOR_B = new byte[32];
    static final byte[] FILE_ID = fileId();
    static final byte[] PHOTO = photo();
    private static final byte[] VOICE = "voice ".repeat(100).getBytes(StandardCharsets.US_ASCII);
    private static final byte[] POSTER = concat(new byte[]{(byte) 0xff, (byte) 0xd8},
                                                "poster".getBytes(StandardCharsets.US_ASCII),
                                                new byte[]{(byte) 0xff, (byte) 0xd9});
    static final byte[] PHOTO_TAIL = posterTail(0x01, 1200, 1600, 0, POSTER);
    static final byte[] VIDEO_TAIL = posterTail(0x02, 1920, 1080, 15_000, POSTER);
    static final long FILE_TS = 1_766_400_000L;
    static final byte[] SIG_PATTERN = range(0x40, 0x80);

    private KeyPair authorPair;
    private KeyPair selfPair;
    /** The history-signing keys this device learned live, by member key. */
    private final Map<String, byte[]> known = new HashMap<>();
    /** The rows of files a test stores. */
    private final List<GroupMessage> stored = new ArrayList<>();
    /** Where the bytes of a file are when they all came, by row. */
    private final Map<GroupMessage, String> complete = new HashMap<>();
    /** The paths whose bytes have the hash a check asks for. */
    private final List<String> goodPaths = new ArrayList<>();
    private final Map<String, String> tails = new TreeMap<>();
    private int ourHashes = 0;
    /** How many times the bytes of a member's file were read for their hash. */
    private int hashed = 0;
    private byte[] ourSha256;

    @Before
    public void setUp() throws Exception
    {
        final KeyPairGenerator generator = KeyPairGenerator.getInstance("Ed25519");
        authorPair = generator.generateKeyPair();
        selfPair = generator.generateKeyPair();
        ourSha256 = sha256(PHOTO);
        GroupFileSignature.useForTest(new GroupFileSignature.Rows()
        {
            @Override
            public List<GroupMessage> theirFiles(final String groupId, final String senderKey, final String fileIdHex)
            {
                final List<GroupMessage> out = new ArrayList<>();
                for (final GroupMessage m : stored)
                {
                    if (m.group_identifier.equalsIgnoreCase(groupId) && m.msg_id_hash.equalsIgnoreCase(fileIdHex)
                        && m.direction == 0 && (senderKey == null || senderKey.equalsIgnoreCase(
                            m.tox_group_peer_pubkey)))
                    {
                        out.add(m);
                    }
                }
                return out;
            }

            @Override
            public void keep(final GroupMessage row, final long ts, final String sha256Hex, final String sigHex,
                             final String tailSha256Hex)
            {
                row.file_sig_ts = ts;
                row.file_sha256 = sha256Hex;
                row.file_sig = sigHex;
                row.file_tail_sha256 = tailSha256Hex;
            }

            @Override
            public String completePath(final GroupMessage row)
            {
                return complete.get(row);
            }
        }, new GroupFileSignature.Keys()
        {
            @Override
            public String ours(final String groupId)
            {
                return GROUP.equalsIgnoreCase(groupId) ? SELF : null;
            }

            @Override
            public byte[] sign(final String groupId, final byte[] preimage)
            {
                return jdkSign(selfPair, preimage);
            }

            @Override
            public byte[] oursHsk(final String groupId)
            {
                return GROUP.equalsIgnoreCase(groupId) ? raw(selfPair) : null;
            }

            @Override
            public byte[] theirs(final String groupId, final String memberKey)
            {
                return GROUP.equalsIgnoreCase(groupId) ? known.get(memberKey.toUpperCase(Locale.ROOT)) : null;
            }

            @Override
            public boolean verifies(final byte[] preimage, final byte[] sig, final byte[] hskPub)
            {
                return jdkVerify(hskPub, preimage, sig);
            }
        }, new GroupFileSignature.Files()
        {
            @Override
            public byte[] sha256OfOurs(final GroupMessage g)
            {
                ourHashes++;
                return ourSha256;
            }

            @Override
            public boolean hasHash(final String path, final byte[] expected)
            {
                hashed++;
                return goodPaths.contains(path);
            }
        }, Runnable::run);
        GroupFileTails.useForTest(new GroupFileTails.Store()
        {
            @Override
            public String get(final String key)
            {
                return tails.get(key);
            }

            @Override
            public void put(final String key, final String value)
            {
                tails.put(key, value);
            }

            @Override
            public void remove(final String key)
            {
                tails.remove(key);
            }

            @Override
            public Map<String, String> all()
            {
                return new HashMap<>(tails);
            }
        });
    }

    @After
    public void tearDown()
    {
        GroupFileSignature.useForTest(null, null, null, null);
        GroupFileTails.useForTest(null);
    }

    @Test
    public void the_pre_image_and_the_packet_are_those_of_the_shared_vectors() throws Exception
    {
        final byte[] photoName = "photo.jpg".getBytes(StandardCharsets.UTF_8);
        assertVector("2ccf2f74d149e32fe479d5491ae5d5fe71e8d64e8e8d6b4cd1536e5f077b1275", GROUP_A, AUTHOR_A, FILE_ID,
                     FILE_TS, PHOTO.length, sha256(PHOTO), utf8("photo_20261222_101500.jpg"), PHOTO_TAIL);
        assertVector("889f115a48fd5f7e6f8c6dd8313d2b8f1ba96a628c73e1e86fa732167b52f489", GROUP_A, AUTHOR_A, FILE_ID,
                     FILE_TS, VOICE.length, sha256(VOICE), utf8("voice_20261222.file.m4a"), new byte[0]);
        // "Foto morya" in Cyrillic and a waving hand: hashed as UTF-8, never as the UTF-16 of a Java string.
        final String utf8Name = "\u0424\u043e\u0442\u043e \u043c\u043e\u0440\u044f \ud83d\udc4b.jpg";
        assertVector("55f548b8fe3804a58dc7500d6148488340a5c489969cea90ced40118713995da", GROUP_A, AUTHOR_A, FILE_ID,
                     FILE_TS, PHOTO.length, sha256(PHOTO), utf8(utf8Name), new byte[0]);
        // 125 Cyrillic letters of 2 bytes each and ".jpeg": 255 bytes.
        final byte[] longName = utf8("\u044f".repeat(125) + ".jpeg");
        assertEquals(255, longName.length);
        assertVector("39d69817e2fbb942c298fafa2ade8ee9c384ce6149047d58b64b53622b70f9ad", GROUP_A, AUTHOR_A, FILE_ID,
                     FILE_TS, PHOTO.length, sha256(PHOTO), longName, new byte[0]);
        assertVector("067e6ea66cbbf895a3d349091ba0f81fe8d63585543f1603156f347daac6aaa7", GROUP_A, AUTHOR_A, FILE_ID,
                     FILE_TS, (1L << 32) + 1L, sha256(utf8("x")), utf8("film.mp4"), VIDEO_TAIL);
        assertVector("435d24448f7473961344e8239b8f36d3122b76353a63bcf42024461721af0655", GROUP_A, AUTHOR_A, FILE_ID,
                     (1L << 32) + 1L, PHOTO.length, sha256(PHOTO), photoName, PHOTO_TAIL);
        assertVector("05cf0aa17e1c539f04945531728c0366bbfeeedc64d72aa6b9b811d56fb5da15", GROUP_B, AUTHOR_B,
                     new byte[32], 0L, 0L, new byte[32], new byte[0], new byte[0]);

        // A field of the wrong size makes none; a tail over 12,303 bytes is not signed.
        assertNull(GroupFileSignature.preimage(GROUP_A, AUTHOR_A, new byte[31], FILE_TS, 1L, sha256(PHOTO),
                                               photoName, new byte[0]));
        assertNull(GroupFileSignature.preimage(GROUP_A, AUTHOR_A, FILE_ID, FILE_TS, 1L, sha256(PHOTO),
                                               new byte[256], new byte[0]));
        assertNull(GroupFileSignature.preimage(GROUP_A, AUTHOR_A, FILE_ID, FILE_TS, 1L, sha256(PHOTO), photoName,
                                               new byte[12_304]));
        assertNotNull(GroupFileSignature.preimage(GROUP_A, AUTHOR_A, FILE_ID, FILE_TS, 1L, sha256(PHOTO), photoName,
                                                  new byte[12_303]));

        final byte[] packet = GroupFileSignature.packet(FILE_ID, FILE_TS, sha256(PHOTO), SIG_PATTERN);
        assertNotNull(packet);
        assertEquals(144, packet.length);
        assertEquals("b48099cd78ce2d0cc0abeee3c02ea2f5cfa643ce98f1b2555be491b3ec580594", hex(sha256(packet)));
        final GroupFileSignature.Signed read = GroupFileSignature.read(packet, packet.length);
        assertNotNull(read);
        assertArrayEquals(FILE_ID, read.fileId);
        assertEquals(hex(FILE_ID).toUpperCase(Locale.ROOT), read.fileIdHex);
        assertEquals(FILE_TS, read.ts);
        assertArrayEquals(sha256(PHOTO), read.sha256);
        assertArrayEquals(SIG_PATTERN, read.sig);

        // Another length, version or id is none to keep; one of another length goes nowhere else either.
        assertNull(GroupFileSignature.read(Arrays.copyOf(packet, 143), 143));
        assertNull(GroupFileSignature.read(Arrays.copyOf(packet, 145), 145));
        assertTrue(GroupFileSignature.isFileSignature(Arrays.copyOf(packet, 145), 145));
        final byte[] v1 = packet.clone();
        v1[6] = 0x01;
        assertNull(GroupFileSignature.read(v1, v1.length));
        assertFalse(GroupFileSignature.isFileSignature(v1, v1.length));
        final byte[] live = packet.clone();
        live[7] = 0x51;
        assertFalse(GroupFileSignature.isFileSignature(live, live.length));
        assertFalse(GroupLiveSignature.isLiveSignature(packet, packet.length));
        // Never a short packet.
        assertNull(GroupFileSignature.packet(new byte[31], FILE_TS, sha256(PHOTO), SIG_PATTERN));
        assertNull(GroupFileSignature.packet(FILE_ID, FILE_TS, new byte[31], SIG_PATTERN));
        assertNull(GroupFileSignature.packet(FILE_ID, FILE_TS, sha256(PHOTO), new byte[63]));
        assertNull(GroupFileSignature.packet(FILE_ID, FILE_TS, sha256(PHOTO), null));
    }

    @Test
    public void what_a_begin_or_a_01_11_says_makes_the_pre_image_of_the_vectors() throws Exception
    {
        // A BEGIN of v1 with its tail.
        assertEquals(25, PHOTO_TAIL.length);
        final GroupFileSignature.Offer begin = GroupFileSignature.ofBegin(
                begin(FILE_ID, FILE_TS, utf8("photo_20261222_101500.jpg"), PHOTO.length, PHOTO_TAIL), 315 + 25);
        assertNotNull(begin);
        assertEquals(hex(FILE_ID).toUpperCase(Locale.ROOT), begin.fileIdHex);
        assertArrayEquals(PHOTO_TAIL, begin.tail);
        assertNull(begin.dataSha256);
        assertEquals("2ccf2f74d149e32fe479d5491ae5d5fe71e8d64e8e8d6b4cd1536e5f077b1275",
                     hex(sha256(preimageOf(GROUP_A, AUTHOR_A, begin, sha256(PHOTO)))));

        // A name that fills its field: all 255 bytes, no zero after them.
        final byte[] longName = utf8("\u044f".repeat(125) + ".jpeg");
        final byte[] full = begin(FILE_ID, FILE_TS, longName, PHOTO.length, new byte[0]);
        final GroupFileSignature.Offer named = GroupFileSignature.ofBegin(full, full.length);
        assertNotNull(named);
        assertEquals(255, named.name.length);
        assertEquals("39d69817e2fbb942c298fafa2ade8ee9c384ce6149047d58b64b53622b70f9ad",
                     hex(sha256(preimageOf(GROUP_A, AUTHOR_A, named, sha256(PHOTO)))));

        // A 01 11: its size is the length of its bytes, the hash theirs, and it has no tail.
        final byte[] single = single(FILE_ID, FILE_TS, utf8("voice_20261222.file.m4a"), VOICE);
        final GroupFileSignature.Offer one = GroupFileSignature.ofSingle(single, single.length);
        assertNotNull(one);
        assertEquals(VOICE.length, one.size);
        assertEquals(0, one.tail.length);
        assertArrayEquals(sha256(VOICE), one.dataSha256);
        assertEquals("889f115a48fd5f7e6f8c6dd8313d2b8f1ba96a628c73e1e86fa732167b52f489",
                     hex(sha256(preimageOf(GROUP_A, AUTHOR_A, one, one.dataSha256))));

        // Its created is 4 bytes without a sign.
        final GroupFileSignature.Offer late = GroupFileSignature.ofBegin(
                begin(FILE_ID, 0xF000_0000L, utf8("a.jpg"), 9L, new byte[0]), 315);
        assertNotNull(late);
        assertEquals(0xF000_0000L, late.created);

        // A tail of 12,303 bytes is signed, one more is not; a BEGIN of v2, a 01 11 as a BEGIN and a BEGIN as a 01 11
        // say nothing; nor a length the buffer does not hold.
        assertNotNull(GroupFileSignature.ofBegin(begin(FILE_ID, FILE_TS, utf8("a.jpg"), 9L, new byte[12_303]),
                                                 315 + 12_303));
        assertNull(GroupFileSignature.ofBegin(begin(FILE_ID, FILE_TS, utf8("a.jpg"), 9L, new byte[12_304]),
                                              315 + 12_304));
        final byte[] v2 = begin(FILE_ID, FILE_TS, utf8("a.jpg"), 9L, new byte[0]);
        v2[6] = 0x02;
        assertNull(GroupFileSignature.ofBegin(v2, v2.length));
        assertNull(GroupFileSignature.ofBegin(single, single.length));
        assertNull(GroupFileSignature.ofSingle(full, full.length));
        assertNull(GroupFileSignature.ofBegin(full, full.length + 1));
        assertNull(GroupFileSignature.ofBegin(Arrays.copyOf(full, 314), 314));
        assertNull(GroupFileSignature.ofSingle(Arrays.copyOf(single, 299), 299));
    }

    @Test
    public void the_begin_this_build_sends_is_read_as_it_was_written()
    {
        final GroupMessage g = ours("notes.pdf");
        g.sent_timestamp = FILE_TS * 1000L + 731L;
        final byte[] beginPkt = NgcGroupFileTransfer.beginPacketFor(g, FILE_ID, PHOTO.length, 1,
                                                                    NgcGroupFileTransfer.VERSION_V1, null, true);
        assertNotNull(beginPkt);
        final GroupFileSignature.Offer offer = GroupFileSignature.ofBegin(beginPkt, beginPkt.length);
        assertNotNull(offer);
        assertArrayEquals(FILE_ID, offer.fileId);
        assertEquals(FILE_TS, offer.created);
        assertEquals(PHOTO.length, offer.size);
        assertArrayEquals(utf8("notes.pdf"), offer.name);
        assertEquals(0, offer.tail.length);
    }

    @Test
    public void a_file_of_ours_goes_with_its_signature_and_its_row_keeps_it_with_the_tail()
    {
        final GroupMessage g = ours("photo_20261222_101500.jpg");
        final byte[] beginPkt = begin(FILE_ID, FILE_TS, utf8(g.file_name), PHOTO.length, PHOTO_TAIL);
        final byte[] p = GroupFileSignature.forOurBegin(g, beginPkt);
        assertNotNull(p);
        final GroupFileSignature.Signed s = GroupFileSignature.read(p, p.length);
        assertNotNull(s);
        assertArrayEquals(FILE_ID, s.fileId);
        assertEquals(FILE_TS, s.ts);
        assertArrayEquals(sha256(PHOTO), s.sha256);
        final GroupFileSignature.Offer offer = GroupFileSignature.ofBegin(beginPkt, beginPkt.length);
        assertTrue(jdkVerify(raw(selfPair), preimageOf(NgcHskStore.fromHex(GROUP), NgcHskStore.fromHex(SELF), offer,
                                                       sha256(PHOTO)), s.sig));

        // Its row keeps what the records of the file carry, the tail as it went.
        assertEquals(FILE_TS, g.file_sig_ts);
        assertEquals(hex(sha256(PHOTO)), g.file_sha256);
        assertEquals(hex(s.sig), g.file_sig);
        assertEquals(hex(sha256(PHOTO_TAIL)), g.file_tail_sha256);
        assertArrayEquals(PHOTO_TAIL, GroupFileTails.get(GROUP, g.msg_id_hash));
        assertEquals(1, ourHashes);

        // The file is hashed once: a BEGIN of it again signs the hash its row keeps.
        assertNotNull(GroupFileSignature.forOurBegin(g, beginPkt));
        assertEquals(1, ourHashes);

        // A 01 11 signs the hash of its own bytes.
        final GroupMessage voice = ours("voice_20261222.file.m4a");
        final byte[] single = single(FILE_ID, FILE_TS, utf8(voice.file_name), VOICE);
        final byte[] q = GroupFileSignature.forOurSingle(voice, single);
        assertNotNull(q);
        final GroupFileSignature.Signed t = GroupFileSignature.read(q, q.length);
        assertNotNull(t);
        assertArrayEquals(sha256(VOICE), t.sha256);
        assertTrue(jdkVerify(raw(selfPair), preimageOf(NgcHskStore.fromHex(GROUP), NgcHskStore.fromHex(SELF),
                                                       GroupFileSignature.ofSingle(single, single.length),
                                                       sha256(VOICE)), t.sig));
        assertEquals(hex(sha256(new byte[0])), voice.file_tail_sha256);
        assertEquals(1, ourHashes);

        // None for a member's file, a BEGIN of v2, a BEGIN of another file, a file it cannot read, a group that is
        // not there.
        final GroupMessage theirs = ours("a.jpg");
        theirs.direction = 0;
        assertNull(GroupFileSignature.forOurBegin(theirs, beginPkt));
        final byte[] v2 = beginPkt.clone();
        v2[6] = 0x02;
        assertNull(GroupFileSignature.forOurBegin(ours("a.jpg"), v2));
        final GroupMessage another = ours("a.jpg");
        another.msg_id_hash = "C3".repeat(32);
        assertNull(GroupFileSignature.forOurBegin(another, beginPkt));
        ourSha256 = null;
        assertNull(GroupFileSignature.forOurBegin(ours("a.jpg"), beginPkt));
        ourSha256 = sha256(PHOTO);
        final GroupMessage elsewhere = ours("a.jpg");
        elsewhere.group_identifier = "77".repeat(32);
        assertNull(GroupFileSignature.forOurBegin(elsewhere, beginPkt));
        assertNull(GroupFileSignature.forOurBegin(null, beginPkt));
        assertNull(GroupFileSignature.forOurSingle(ours("a.jpg"), beginPkt));
    }

    @Test
    public void a_members_signature_is_kept_only_from_the_peer_of_its_begin_over_what_the_begin_said()
            throws Exception
    {
        final GroupMessage row = stored(theirs(AUTHOR));
        // A row of another member under the same id, and that member's own key.
        final GroupMessage others = stored(theirs(OTHER));
        final KeyPair otherPair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        final byte[] beginPkt = begin(FILE_ID, FILE_TS, utf8("photo_20261222_101500.jpg"), PHOTO.length, PHOTO_TAIL);
        final GroupFileSignature.Offer offer = GroupFileSignature.ofBegin(beginPkt, beginPkt.length);
        final byte[] good = jdkSign(authorPair, preimageOf(NgcHskStore.fromHex(GROUP), NgcHskStore.fromHex(AUTHOR),
                                                           offer, sha256(PHOTO)));

        // No BEGIN of the file came: nothing to check it against.
        take(AUTHOR, FILE_TS, sha256(PHOTO), good, NOW);
        known.put(AUTHOR, raw(authorPair));
        take(AUTHOR, FILE_TS, sha256(PHOTO), good, NOW);
        assertNull(row.file_sig);

        GroupFileSignature.onOffer(GROUP, AUTHOR, offer, NOW);
        assertEquals(1, GroupFileSignature.offers());
        // Another peer than the BEGIN's sends it, or one of its own over what that BEGIN said: its row keeps nothing.
        known.put(OTHER, raw(otherPair));
        take(OTHER, FILE_TS, sha256(PHOTO), good, NOW);
        take(OTHER, FILE_TS, sha256(PHOTO), jdkSign(otherPair, preimageOf(NgcHskStore.fromHex(GROUP),
                                                                          NgcHskStore.fromHex(OTHER), offer,
                                                                          sha256(PHOTO))), NOW);
        assertNull(others.file_sig);
        // Another time, another hash, a signature of other bytes.
        take(AUTHOR, FILE_TS + 1L, sha256(PHOTO), good, NOW);
        take(AUTHOR, FILE_TS, sha256(VOICE), good, NOW);
        take(AUTHOR, FILE_TS, sha256(PHOTO), jdkSign(selfPair, preimageOf(NgcHskStore.fromHex(GROUP),
                                                                           NgcHskStore.fromHex(AUTHOR), offer,
                                                                           sha256(PHOTO))), NOW);
        assertNull(row.file_sig);
        assertTrue(tails.isEmpty());
        // A key this device never learned.
        known.remove(AUTHOR);
        take(AUTHOR, FILE_TS, sha256(PHOTO), good, NOW);
        assertNull(row.file_sig);

        known.put(AUTHOR, raw(authorPair));
        take(AUTHOR, FILE_TS, sha256(PHOTO), good, NOW + 1_000L);
        assertEquals(FILE_TS, row.file_sig_ts);
        assertEquals(hex(sha256(PHOTO)), row.file_sha256);
        assertEquals(hex(good), row.file_sig);
        assertEquals(hex(sha256(PHOTO_TAIL)), row.file_tail_sha256);
        assertArrayEquals(PHOTO_TAIL, GroupFileTails.get(GROUP, row.msg_id_hash));

        // Another member's row of the id keeps nothing of it.
        assertNull(others.file_sig);

        // A BEGIN of more than 2 minutes ago waits no more.
        final GroupMessage later = stored(theirs(AUTHOR));
        later.msg_id_hash = "C3".repeat(32);
        final byte[] laterId = NgcHskStore.fromHex(later.msg_id_hash);
        final GroupFileSignature.Offer old = GroupFileSignature.ofBegin(
                begin(laterId, FILE_TS, utf8("a.jpg"), 9L, new byte[0]), 315);
        GroupFileSignature.onOffer(GROUP, AUTHOR, old, NOW);
        final byte[] oldSig = jdkSign(authorPair, preimageOf(NgcHskStore.fromHex(GROUP), NgcHskStore.fromHex(AUTHOR),
                                                             old, sha256(PHOTO)));
        takeOf(laterId, AUTHOR, FILE_TS, sha256(PHOTO), oldSig, NOW + GroupFileSignature.OFFER_KEPT_MS + 1L);
        assertNull(later.file_sig);
        GroupFileSignature.onOffer(GROUP, AUTHOR, old, NOW);
        takeOf(laterId, AUTHOR, FILE_TS, sha256(PHOTO), oldSig, NOW + GroupFileSignature.OFFER_KEPT_MS);
        assertNotNull(later.file_sig);
        // A file without a tail keeps none.
        assertNull(GroupFileTails.get(GROUP, later.msg_id_hash));

        // Nor one that came more than 2 minutes "after now": the clock was set back since.
        final GroupMessage back = stored(theirs(AUTHOR));
        back.msg_id_hash = "C4".repeat(32);
        final byte[] backId = NgcHskStore.fromHex(back.msg_id_hash);
        final GroupFileSignature.Offer backOffer = GroupFileSignature.ofBegin(
                begin(backId, FILE_TS, utf8("a.jpg"), 9L, new byte[0]), 315);
        final byte[] backSig = jdkSign(authorPair, preimageOf(NgcHskStore.fromHex(GROUP),
                                                              NgcHskStore.fromHex(AUTHOR), backOffer,
                                                              sha256(PHOTO)));
        GroupFileSignature.onOffer(GROUP, AUTHOR, backOffer, NOW);
        takeOf(backId, AUTHOR, FILE_TS, sha256(PHOTO), backSig, NOW - GroupFileSignature.OFFER_KEPT_MS - 1L);
        assertNull(back.file_sig);
        GroupFileSignature.onOffer(GROUP, AUTHOR, backOffer, NOW);
        takeOf(backId, AUTHOR, FILE_TS, sha256(PHOTO), backSig, NOW - 1_000L);
        assertNotNull(back.file_sig);
    }

    @Test
    public void a_begin_of_the_same_id_from_another_peer_takes_nothing_away()
    {
        known.put(AUTHOR, raw(authorPair));
        final GroupMessage row = stored(theirs(AUTHOR));
        final byte[] beginPkt = begin(FILE_ID, FILE_TS, utf8("photo.jpg"), PHOTO.length, PHOTO_TAIL);
        final GroupFileSignature.Offer offer = GroupFileSignature.ofBegin(beginPkt, beginPkt.length);
        GroupFileSignature.onOffer(GROUP, AUTHOR, offer, NOW);
        // Another member's BEGIN of the id, of another name, comes in between: it waits beside the author's.
        GroupFileSignature.onOffer(GROUP, OTHER, GroupFileSignature.ofBegin(
                begin(FILE_ID, FILE_TS, utf8("other.jpg"), 9L, new byte[0]), 315), NOW + 1L);
        assertEquals(2, GroupFileSignature.offers());
        take(AUTHOR, FILE_TS, sha256(PHOTO), jdkSign(authorPair, preimageOf(
                NgcHskStore.fromHex(GROUP), NgcHskStore.fromHex(AUTHOR), offer, sha256(PHOTO))), NOW + 2L);
        assertNotNull(row.file_sig);
    }

    /**
     * KHANDAQ (GRP-28, rule 5): the tail of a BEGIN as kept for its 02 52, which the author's own BEGIN that names a
     * row nobody's gives it (GroupFileRecordClient.namedByItsBegin): only that of the BEGIN of the file and the size
     * from that peer, while its offer is kept, as a copy; none of a 01 11, which carries none.
     */
    @Test
    public void the_tail_of_a_begin_kept_for_its_02_52_is_that_of_its_file_size_and_peer_while_it_is_kept()
    {
        final String fileIdHex = hex(FILE_ID);
        final long size = 9_000_000L;
        final byte[] beginPkt = begin(FILE_ID, FILE_TS, utf8("clip.mp4"), size, VIDEO_TAIL);
        GroupFileSignature.onOffer(GROUP, AUTHOR, GroupFileSignature.ofBegin(beginPkt, beginPkt.length), NOW);
        assertArrayEquals(VIDEO_TAIL, GroupFileSignature.tailOfBegin(GROUP.toUpperCase(Locale.ROOT), fileIdHex,
                                                                     AUTHOR.toLowerCase(Locale.ROOT), size, NOW));
        // Another size, another member, another file: none.
        assertNull(GroupFileSignature.tailOfBegin(GROUP, fileIdHex, AUTHOR, size + 1L, NOW));
        assertNull(GroupFileSignature.tailOfBegin(GROUP, fileIdHex, OTHER, size, NOW));
        assertNull(GroupFileSignature.tailOfBegin(GROUP, hex(range(1, 33)), AUTHOR, size, NOW));
        assertNull(GroupFileSignature.tailOfBegin(null, fileIdHex, AUTHOR, size, NOW));
        // A copy: what is done with it changes nothing kept.
        GroupFileSignature.tailOfBegin(GROUP, fileIdHex, AUTHOR, size, NOW)[0] ^= 1;
        assertArrayEquals(VIDEO_TAIL, GroupFileSignature.tailOfBegin(GROUP, fileIdHex, AUTHOR, size, NOW));
        // Past the time an offer is kept: none.
        assertNull(GroupFileSignature.tailOfBegin(GROUP, fileIdHex, AUTHOR, size,
                                                  NOW + GroupFileSignature.OFFER_KEPT_MS + 1L));
        // A 01 11 of the file: none, while its offer is kept.
        final byte[] single = single(FILE_ID, FILE_TS, utf8("voice_20261222.file.m4a"), VOICE);
        GroupFileSignature.onOffer(GROUP, AUTHOR, GroupFileSignature.ofSingle(single, single.length), NOW);
        assertEquals(1, GroupFileSignature.offers());
        assertNull(GroupFileSignature.tailOfBegin(GROUP, fileIdHex, AUTHOR, VOICE.length, NOW));
    }

    @Test
    public void the_bytes_of_a_01_11_have_to_have_the_signed_hash()
    {
        known.put(AUTHOR, raw(authorPair));
        final GroupMessage row = stored(theirs(AUTHOR));
        final byte[] single = single(FILE_ID, FILE_TS, utf8("voice_20261222.file.m4a"), VOICE);
        final GroupFileSignature.Offer offer = GroupFileSignature.ofSingle(single, single.length);
        GroupFileSignature.onOffer(GROUP, AUTHOR, offer, NOW);
        final byte[] g = NgcHskStore.fromHex(GROUP);
        final byte[] a = NgcHskStore.fromHex(AUTHOR);

        // The author's signature of other bytes under the size and name of these.
        take(AUTHOR, FILE_TS, sha256(PHOTO), jdkSign(authorPair, preimageOf(g, a, offer, sha256(PHOTO))), NOW);
        assertNull(row.file_sig);

        final byte[] good = jdkSign(authorPair, preimageOf(g, a, offer, sha256(VOICE)));
        take(AUTHOR, FILE_TS, sha256(VOICE), good, NOW);
        assertEquals(hex(good), row.file_sig);
        assertEquals(hex(sha256(new byte[0])), row.file_tail_sha256);
        assertTrue(tails.isEmpty());
    }

    @Test
    public void a_file_whose_bytes_do_not_have_the_signed_hash_loses_its_signature()
    {
        known.put(AUTHOR, raw(authorPair));
        final GroupMessage row = stored(theirs(AUTHOR));
        final byte[] beginPkt = begin(FILE_ID, FILE_TS, utf8("photo_20261222_101500.jpg"), PHOTO.length, PHOTO_TAIL);
        final GroupFileSignature.Offer offer = GroupFileSignature.ofBegin(beginPkt, beginPkt.length);
        final byte[] good = jdkSign(authorPair, preimageOf(NgcHskStore.fromHex(GROUP), NgcHskStore.fromHex(AUTHOR),
                                                           offer, sha256(PHOTO)));
        GroupFileSignature.onOffer(GROUP, AUTHOR, offer, NOW);
        take(AUTHOR, FILE_TS, sha256(PHOTO), good, NOW);
        assertNotNull(row.file_sig);

        // All its bytes came, and they have the hash: it stays.
        goodPaths.add("/vfs/good.jpg");
        row.filename_fullpath = "/vfs/good.jpg";
        GroupFileSignature.afterComplete(GROUP, row.msg_id_hash, "/vfs/good.jpg");
        assertNotNull(row.file_sig);
        // Bytes of the id that are not the file of this row (another row's): it stays.
        GroupFileSignature.afterComplete(GROUP, row.msg_id_hash, "/vfs/bad.jpg");
        assertNotNull(row.file_sig);
        // Its bytes, of another hash: it goes, and the tail with it; the row stays as it is.
        row.filename_fullpath = "/vfs/bad.jpg";
        GroupFileSignature.afterComplete(GROUP, row.msg_id_hash, "/vfs/bad.jpg");
        assertNull(row.file_sig);
        assertNull(row.file_sha256);
        assertEquals(0L, row.file_sig_ts);
        assertNull(GroupFileTails.get(GROUP, row.msg_id_hash));
        assertEquals(AUTHOR, row.tox_group_peer_pubkey);

        // A file here whole before its signature came is hashed when it comes.
        complete.put(row, "/vfs/bad.jpg");
        GroupFileSignature.onOffer(GROUP, AUTHOR, offer, NOW);
        take(AUTHOR, FILE_TS, sha256(PHOTO), good, NOW);
        assertNull(row.file_sig);
        complete.put(row, "/vfs/good.jpg");
        take(AUTHOR, FILE_TS, sha256(PHOTO), good, NOW);
        assertEquals(hex(good), row.file_sig);
        // The same signature again, after a BEGIN again: kept already, the bytes are not read again.
        final int before = hashed;
        take(AUTHOR, FILE_TS, sha256(PHOTO), good, NOW);
        assertEquals(before, hashed);
        assertEquals(hex(good), row.file_sig);
        // A row without a signature is not hashed at all.
        final GroupMessage plain = stored(theirs(AUTHOR));
        plain.msg_id_hash = "C3".repeat(32);
        plain.filename_fullpath = "/vfs/plain.jpg";
        GroupFileSignature.afterComplete(GROUP, plain.msg_id_hash, "/vfs/plain.jpg");
        assertEquals(before, hashed);
        assertNull(plain.file_sig);
    }

    @Test
    public void at_most_256_begins_wait_and_the_oldest_goes_first()
    {
        for (int i = 0; i <= GroupFileSignature.OFFERS_MOST; i++)
        {
            final byte[] id = ByteBuffer.allocate(32).putInt(i).array();
            GroupFileSignature.onOffer(GROUP, AUTHOR, GroupFileSignature.ofBegin(
                    begin(id, FILE_TS, utf8("a.jpg"), 9L, new byte[0]), 315), NOW + i);
        }
        assertEquals(GroupFileSignature.OFFERS_MOST, GroupFileSignature.offers());
        known.put(AUTHOR, raw(authorPair));
        final GroupMessage first = stored(theirs(AUTHOR));
        first.msg_id_hash = hex(ByteBuffer.allocate(32).putInt(0).array()).toUpperCase(Locale.ROOT);
        final GroupMessage second = stored(theirs(AUTHOR));
        second.msg_id_hash = hex(ByteBuffer.allocate(32).putInt(1).array()).toUpperCase(Locale.ROOT);
        for (final GroupMessage m : new GroupMessage[]{first, second})
        {
            final byte[] id = NgcHskStore.fromHex(m.msg_id_hash);
            final GroupFileSignature.Offer offer = GroupFileSignature.ofBegin(
                    begin(id, FILE_TS, utf8("a.jpg"), 9L, new byte[0]), 315);
            takeOf(id, AUTHOR, FILE_TS, sha256(PHOTO), jdkSign(authorPair, preimageOf(
                    NgcHskStore.fromHex(GROUP), NgcHskStore.fromHex(AUTHOR), offer, sha256(PHOTO))), NOW + 300L);
        }
        assertNull(first.file_sig);
        assertNotNull(second.file_sig);
    }

    @Test
    public void a_tail_is_kept_25_hours_and_goes_with_its_file()
    {
        final String id = hex(FILE_ID).toUpperCase(Locale.ROOT);
        GroupFileTails.keep(GROUP.toUpperCase(Locale.ROOT), id, PHOTO_TAIL, NOW);
        assertArrayEquals(PHOTO_TAIL, GroupFileTails.get(GROUP, id.toLowerCase(Locale.ROOT)));
        assertEquals(1, tails.size());
        assertTrue(tails.keySet().iterator().next().startsWith("kqftail:" + GROUP + "|"));
        // No tail, no row.
        GroupFileTails.keep(GROUP, "C3".repeat(32), new byte[0], NOW);
        GroupFileTails.keep(GROUP, "C4".repeat(32), null, NOW);
        GroupFileTails.keep(null, "C5".repeat(32), PHOTO_TAIL, NOW);
        assertEquals(1, tails.size());

        // The tails kept longer go when one is kept, at most once an hour; a row that does not read as one too.
        final String broken = "kqftail:" + GROUP + "|broken";
        tails.put(broken, "no time");
        final long hour = GroupFileTails.PRUNE_EVERY_MS;
        GroupFileTails.keep(GROUP, "C6".repeat(32), VIDEO_TAIL, NOW + hour / 2L);
        assertEquals(3, tails.size());
        GroupFileTails.keep(GROUP, "C7".repeat(32), VIDEO_TAIL, NOW + 2L * hour);
        assertFalse(tails.containsKey(broken));
        assertEquals(3, tails.size());
        GroupFileTails.keep(GROUP, "C8".repeat(32), VIDEO_TAIL, NOW + GroupFileTails.KEPT_MS + hour);
        assertNull(GroupFileTails.get(GROUP, id));
        assertNull(GroupFileTails.get(GROUP, "C6".repeat(32)));
        assertArrayEquals(VIDEO_TAIL, GroupFileTails.get(GROUP, "C7".repeat(32)));
        assertArrayEquals(VIDEO_TAIL, GroupFileTails.get(GROUP, "C8".repeat(32)));
        assertEquals(2, tails.size());

        GroupFileTails.forget(GROUP, "C7".repeat(32));
        assertNull(GroupFileTails.get(GROUP, "C7".repeat(32)));
        assertEquals(1, tails.size());
        // A signature of the file over no tail: the one kept before goes.
        GroupFileTails.keep(GROUP, "C8".repeat(32), new byte[0], NOW + GroupFileTails.KEPT_MS + hour);
        assertTrue(tails.isEmpty());
    }

    @Test
    public void it_is_wired_where_files_go_and_come()
    {
        final String main = read(JAVA + "MainActivity.java");
        assertInOrder(bare(body(main, "static void android_tox_callback_group_custom_packet_cb_method(")),
                      "if(is_group_muted_or_kicked_peer(group_number,peer_id))",
                      "if(GroupFileSignature.isFileSignature(data,length)){GroupFileSignature.onPacket(group_number,"
                      + "peer_id,data,length);return;}",
                      "handle_incoming_group_file(group_number,peer_id,data,length,");
        assertInOrder(bare(body(main, "static void android_tox_callback_group_custom_private_packet_cb_method(")),
                      "if(is_group_muted_or_kicked_peer(group_number,peer_id))",
                      "if(GroupFileSignature.isFileSignature(data,length)){GroupFileSignature.onPacket(group_number,"
                      + "peer_id,data,length);return;}",
                      "if(routeNgcChunkedFileTransferPacket(group_number,peer_id,data,length))");
        // The poster of a file goes with it, here and when its author deletes it.
        assertTrue(bare(body(main, "static void delete_files_of_group_message(")).startsWith(
                "{if(m_to_delete.TRIFA_MESSAGE_TYPE==TRIFA_MSG_FILE.value){GroupFileTails.forget("
                + "m_to_delete.group_identifier,m_to_delete.msg_id_hash);}"));
        assertInOrder(bare(body(read(JAVA + "HelperMessageDelete.java"), "static void handleIncomingGroupDelete(")),
                      "if(isFile){GroupFileTails.forget(gm.group_identifier,gm.msg_id_hash);}",
                      "orma.deleteFromGroupMessage().idEq(gm.id).execute();");

        // Ours: hashed before its first BEGIN, its signature right after each BEGIN to the member it went to.
        final String transfer = read(JAVA + "NgcGroupFileTransfer.java");
        final String paced = bare(body(transfer, "private static final class PacedSend"));
        assertTrue(paced.contains("intbegin(){fileSignature=GroupFileSignature.forOurBegin(g,beginPkt);"
                                  + "returnsend(beginPkt,true);}"));
        assertInOrder(paced, "if(isBegin){begun.add(peerId);GroupFileSignature.toMember(groupNum,peerId,"
                             + "fileSignature);HelperFileReply.sendToMember(groupNum,peerId,g);");
        assertInOrder(paced, "begun.add(peerId);HelperGeneric.logI(TAG,\"send:begintomemberthatcamepeer=\"+peerId);"
                             + "GroupFileSignature.toMember(groupNum,peerId,fileSignature);"
                             + "HelperFileReply.sendToMember(groupNum,peerId,g);");
        // A 01 11: signed before it goes, to the group right after it.
        final String helper = read(JAVA + "HelperGroup.java");
        assertInOrder(bare(body(helper, "static void send_group_image(")),
                      "finalbyte[]fileSignature=GroupFileSignature.forOurSingle(g,data);",
                      "finalintsendRes=tox_group_send_custom_packet(groupNum,",
                      "NgcGroupFileTransfer.spendPace(data_length,members.length,overRelay);"
                      + "GroupFileSignature.toGroup(groupNum,fileSignature);HelperFileReply.sendToGroup(groupNum,g);");

        // Theirs: each BEGIN of v1 and each 01 11 waits for its signature; a file whole is hashed.
        assertInOrder(bare(body(transfer, "static void handleIncomingBegin(")),
                      "finalStringbeginFromPubkey=peerPubkeyOf(groupNumber,peerId);",
                      "if(v2==null){BeginTail.keep(msgIdHex,BeginTail.of(data,Math.min(length,data.length)));"
                      + "GroupFileSignature.onOffer(groupId,beginFromPubkey,GroupFileSignature.ofBegin(data,"
                      + "Math.min(length,data.length)),System.currentTimeMillis());}",
                      "if(isReceiveAlreadyComplete(groupId,msgIdHex))");
        assertInOrder(bare(body(transfer, "private static void completeReceive(")),
                      "HelperGroup.handle_incoming_group_file_complete(groupNumber,peerId,asm);",
                      "if(versionOf(asm.totalSize)!=VERSION_V2){GroupFileSignature.afterComplete(asm.groupId,"
                      + "msgIdHex,asm.outPath);}");
        assertInOrder(bare(body(helper, "static void handle_incoming_group_file(")),
                      "if(HelperMessageDelete.isDeletedGroupFile(group_id,peer_pubkey,m.msg_id_hash))",
                      "GroupFileSignature.onOffer(m.group_identifier,peer_pubkey,GroupFileSignature.ofSingle(data,"
                      + "(int)length),System.currentTimeMillis());",
                      "insert_into_group_message_db(m,");
    }

    @Test
    public void a_file_of_ours_is_hashed_and_signed_on_a_thread_of_its_send_never_on_the_main_thread()
    {
        // forOurBegin reads the whole file the first time (up to 200 MiB): only PacedSend.begin calls it, PacedSend is
        // private to NgcGroupFileTransfer, and its begin runs only in the two senders, which run only on the workers
        // of a send (SEND_EXECUTOR or RESEND_EXECUTOR), a resend and the answer to a REQUEST too, and on
        // SMALL_SEND_EXECUTOR for a file of one packet while rule 7 holds for it. A 01 11 is signed in
        // send_group_image, which runs only on SMALL_SEND_EXECUTOR. Across all sources the text is only stripped of
        // its blanks, comments too: a "/*" in a string of another file would hide what follows it from bare().
        final String all = mainSources().replaceAll("\\s+", "");
        assertEquals(2, count(all, "forOurBegin("));
        assertEquals(1, count(all, "GroupFileSignature.forOurBegin(g,beginPkt);"));
        assertEquals(2, count(all, "forOurSingle("));
        assertEquals(1, count(all, "GroupFileSignature.forOurSingle(g,data);"));
        assertEquals(2, count(all, "send_group_image("));

        final String source = read(JAVA + "NgcGroupFileTransfer.java");
        final String transfer = bare(source);
        assertTrue(transfer.contains("privatestaticfinalclassPacedSend{"));
        assertTrue(bare(body(source, "private static final class PacedSend")).contains(
                "intbegin(){fileSignature=GroupFileSignature.forOurBegin(g,beginPkt);"));
        assertEquals(2, count(transfer, ".begin()"));
        assertEquals(1, count(bare(body(source, "private static void sendChunkedFrom(")), "send.begin()"));
        assertEquals(1, count(bare(body(source, "private static void sendGroupFileSelectiveOnWorker(")),
                              "send.begin()"));
        assertEquals(2, count(transfer, "sendChunkedFrom("));
        assertEquals(1, count(bare(body(source, "private static void sendGroupFileChunkedOnWorker(")),
                              "sendChunkedFrom(g,"));
        assertEquals(2, count(transfer, "sendGroupFileSelectiveOnWorker("));
        assertEquals(3, count(transfer, "sendGroupFileChunkedOnWorker("));
        assertInOrder(transfer, "finalExecutorServiceexec=isUserSend?SEND_EXECUTOR:RESEND_EXECUTOR;",
                      "exec.execute(()->{try{if(serveKey!=null){sendGroupFileSelectiveOnWorker(g,targetPeerId,"
                      + "memberKey,serveKey);}else{sendGroupFileChunkedOnWorker(g,targetPeerId,memberKey);}}");
        assertInOrder(transfer, "SMALL_SEND_EXECUTOR.execute(()->{try{",
                      "{sendGroupFileChunkedOnWorker(g,-1L,null);}else{HelperGroup.send_group_image(g);}}finally{");
    }

    // ---- values ----

    /** Every source of the app's package, as one text. */
    private static String mainSources()
    {
        File dir = new File(JAVA);
        if (!dir.isDirectory())
        {
            dir = new File("app/" + JAVA);
        }
        final File[] files = dir.listFiles((d, name) -> name.endsWith(".java"));
        assertNotNull(files);
        assertTrue(files.length > 100);
        final StringBuilder all = new StringBuilder();
        for (final File f : files)
        {
            all.append(read(JAVA + f.getName())).append('\n');
        }
        return all.toString();
    }

    private static int count(final String text, final String part)
    {
        int n = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + part.length()))
        {
            n++;
        }
        return n;
    }

    private void take(final String from, final long ts, final byte[] sha256, final byte[] sig, final long nowMs)
    {
        takeOf(FILE_ID, from, ts, sha256, sig, nowMs);
    }

    private static void takeOf(final byte[] fileId, final String from, final long ts, final byte[] sha256,
                               final byte[] sig, final long nowMs)
    {
        final byte[] packet = GroupFileSignature.packet(fileId, ts, sha256, sig);
        assertNotNull(packet);
        GroupFileSignature.take(GROUP, from, GroupFileSignature.read(packet, packet.length), nowMs);
    }

    private GroupMessage stored(final GroupMessage m)
    {
        stored.add(m);
        return m;
    }

    private static GroupMessage theirs(final String sender)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = GROUP;
        m.tox_group_peer_pubkey = sender;
        m.direction = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        m.msg_id_hash = hex(FILE_ID).toUpperCase(Locale.ROOT);
        return m;
    }

    private static GroupMessage ours(final String fileName)
    {
        final GroupMessage m = theirs(SELF);
        m.direction = 1;
        m.file_name = fileName;
        return m;
    }

    private static void assertVector(final String expected, final byte[] groupId, final byte[] authorPub,
                                     final byte[] fileId, final long ts, final long size, final byte[] fileSha256,
                                     final byte[] name, final byte[] tail) throws Exception
    {
        final byte[] pre = GroupFileSignature.preimage(groupId, authorPub, fileId, ts, size, fileSha256, name, tail);
        assertNotNull(pre);
        assertEquals(220, pre.length);
        assertEquals(expected, hex(sha256(pre)));
    }

    private static byte[] preimageOf(final byte[] groupId, final byte[] authorPub,
                                     final GroupFileSignature.Offer offer, final byte[] fileSha256)
    {
        return GroupFileSignature.preimage(groupId, authorPub, offer.fileId, offer.created, offer.size, fileSha256,
                                           offer.name, offer.tail);
    }

    /** A BEGIN of v1 as docs/LARGE-FILES.md lays it out: 315 bytes, the tail after them. */
    static byte[] begin(final byte[] fileId, final long created, final byte[] name, final long size,
                        final byte[] tail)
    {
        final ByteBuffer b = ByteBuffer.allocate(315 + tail.length);
        b.put(NgcHistSigParser.MAGIC).put((byte) 0x01).put((byte) 0x12).put(fileId).putInt((int) created);
        b.put(Arrays.copyOf(name, 255)).putLong(size).putInt(36_000).putInt((int) ((size + 35_999L) / 36_000L));
        b.put(tail);
        return b.array();
    }

    /** A 01 11: 299 bytes and the file's bytes after them. */
    static byte[] single(final byte[] fileId, final long created, final byte[] name, final byte[] bytes)
    {
        final ByteBuffer b = ByteBuffer.allocate(299 + bytes.length);
        b.put(NgcHistSigParser.MAGIC).put((byte) 0x01).put((byte) 0x11).put(fileId).putInt((int) created);
        b.put(Arrays.copyOf(name, 255)).put(bytes);
        return b.array();
    }

    private static byte[] posterTail(final int kind, final int width, final int height, final int lengthMs,
                                     final byte[] poster)
    {
        final ByteBuffer b = ByteBuffer.allocate(15 + poster.length);
        b.put("KQM".getBytes(StandardCharsets.US_ASCII)).put((byte) 0x01).put((byte) kind);
        b.putShort((short) width).putShort((short) height).putInt(lengthMs).putShort((short) poster.length);
        b.put(poster);
        return b.array();
    }

    private static byte[] fileId()
    {
        final byte[] id = new byte[32];
        id[0] = (byte) 0xff;
        for (int i = 1; i <= 30; i++)
        {
            id[i] = (byte) i;
        }
        return id;
    }

    private static byte[] photo()
    {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(0xff);
        out.write(0xd8);
        out.write(0xff);
        out.write(0xe0);
        for (int k = 0; k < 4; k++)
        {
            for (int i = 0; i < 256; i++)
            {
                out.write(i);
            }
        }
        out.write(0xff);
        out.write(0xd9);
        return out.toByteArray();
    }

    private static byte[] range(final int from, final int to)
    {
        final byte[] out = new byte[to - from];
        for (int i = 0; i < out.length; i++)
        {
            out[i] = (byte) (from + i);
        }
        return out;
    }

    private static byte[] filled(final int length, final int value)
    {
        final byte[] out = new byte[length];
        Arrays.fill(out, (byte) value);
        return out;
    }

    private static byte[] concat(final byte[]... parts)
    {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (final byte[] p : parts)
        {
            out.write(p, 0, p.length);
        }
        return out.toByteArray();
    }

    static byte[] utf8(final String s)
    {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    static byte[] sha256(final byte[] data)
    {
        try
        {
            return MessageDigest.getInstance("SHA-256").digest(data);
        }
        catch (Exception e)
        {
            throw new AssertionError(e);
        }
    }

    static String hex(final byte[] data)
    {
        return NgcHskStore.toHex(data);
    }

    /** The 32 bytes of a JDK Ed25519 public key, as libsodium and the wire hold it. */
    static byte[] raw(final KeyPair pair)
    {
        final byte[] encoded = pair.getPublic().getEncoded();
        return Arrays.copyOfRange(encoded, encoded.length - 32, encoded.length);
    }

    static byte[] jdkSign(final KeyPair pair, final byte[] message)
    {
        try
        {
            final Signature signer = Signature.getInstance("Ed25519");
            signer.initSign(pair.getPrivate());
            signer.update(message);
            return signer.sign();
        }
        catch (Exception e)
        {
            throw new AssertionError(e);
        }
    }

    static boolean jdkVerify(final byte[] rawPublicKey, final byte[] message, final byte[] signature)
    {
        try
        {
            final byte[] encoded = new byte[X509_PREFIX.length + rawPublicKey.length];
            System.arraycopy(X509_PREFIX, 0, encoded, 0, X509_PREFIX.length);
            System.arraycopy(rawPublicKey, 0, encoded, X509_PREFIX.length, rawPublicKey.length);
            final PublicKey key = KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(encoded));
            final Signature verifier = Signature.getInstance("Ed25519");
            verifier.initVerify(key);
            verifier.update(message);
            return verifier.verify(signature);
        }
        catch (Exception e)
        {
            return false;
        }
    }
}
