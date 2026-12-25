package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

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
 * KHANDAQ (task 40, DESIGN-ngc-signed-history-sync.md section 11): the author's signature of a text, 02 51. Its bytes
 * are those of the shared vectors (ngc_histsync_vectors.py, live-signature-*). Here it is signed and checked with the
 * JDK's Ed25519, as libsodium does in the app: a member keeps it only over the words of that member's text of that id,
 * with a key this device knows; a signature that came first waits 60 s for its text; and what a member keeps makes the
 * author's signed copy (02 02), which verifies at the receiver. GroupRelayedHistoryTest runs it through the receive and
 * serve paths of the app.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GroupLiveSignatureTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String GROUP = "5d3b7e7f4a1c2b9e8d0f6a5c4b3a29181716151413121110a0b0c0d0e0f00102";
    private static final String AUTHOR = "A1".repeat(32);
    private static final String OTHER = "B2".repeat(32);
    private static final String SELF = "0E".repeat(32);
    private static final int ID = 0x0A000020;
    private static final long TS = 1_754_870_400L;
    private static final String WORDS = "Is the lesson at five?";
    private static final String EDIT = "Is the lesson at six?";
    /** The DER of an X.509 Ed25519 public key, before its 32 bytes (RFC 8410). */
    private static final byte[] X509_PREFIX = {0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00};

    private KeyPair authorPair;
    private KeyPair selfPair;
    /** The history-signing keys this device learned live, by member key. */
    private final Map<String, byte[]> known = new HashMap<>();
    private final List<byte[]> sent = new ArrayList<>();

    @Before
    public void setUp() throws Exception
    {
        final KeyPairGenerator generator = KeyPairGenerator.getInstance("Ed25519");
        authorPair = generator.generateKeyPair();
        selfPair = generator.generateKeyPair();
        GroupLiveSignature.useForTest(new GroupLiveSignature.Rows()
        {
            @Override
            public List<GroupMessage> theirTexts(final String groupId, final String author, final String messageIdHex)
            {
                // No database here: a test hands the rows over with beforeInsert or takes them as stored below.
                final List<GroupMessage> out = new ArrayList<>();
                for (int i = STORED.size() - 1; i >= 0; i--)
                {
                    final GroupMessage m = STORED.get(i);
                    if (m.group_identifier.equalsIgnoreCase(groupId) && m.tox_group_peer_pubkey.equalsIgnoreCase(author)
                        && m.message_id_tox.equalsIgnoreCase(messageIdHex) && m.direction == 0
                        && m.private_message == 0)
                    {
                        out.add(m);
                    }
                }
                return out;
            }

            @Override
            public void keep(final GroupMessage row, final long ts, final String sigHex)
            {
                row.author_sig_ts = ts;
                row.author_sig = sigHex;
            }
        }, new GroupLiveSignature.Keys()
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
            public byte[] theirs(final String groupId, final String memberKey)
            {
                return GROUP.equalsIgnoreCase(groupId) ? known.get(memberKey.toUpperCase(Locale.ROOT)) : null;
            }

            @Override
            public boolean verifies(final byte[] preimage, final byte[] sig, final byte[] hskPub)
            {
                return jdkVerify(hskPub, preimage, sig);
            }
        }, (groupId, packet) ->
        {
            sent.add(packet);
            return true;
        });
    }

    @After
    public void tearDown()
    {
        GroupLiveSignature.useForTest(null, null, null);
        STORED.clear();
    }

    /** The texts the database holds in a test, the oldest first. */
    private static final List<GroupMessage> STORED = new ArrayList<>();

    @Test
    public void the_packet_is_the_one_of_the_shared_vectors() throws Exception
    {
        final byte[] pattern = new byte[64];
        for (int i = 0; i < pattern.length; i++)
        {
            pattern[i] = (byte) (0x40 + i);
        }
        final byte[] basic = GroupLiveSignature.packet(new byte[]{(byte) 0xde, (byte) 0xad, (byte) 0xbe, (byte) 0xef},
                                                       1_754_870_400L, pattern);
        assertNotNull(basic);
        assertEquals(84, basic.length);
        assertEquals("1e914b038a3e3ab389dc9b02d582b7b78519a70d59ce0b91d55bfdc52bcf5bf2", sha256Hex(basic));
        // The time takes 8 bytes here too: the 4 of 01 02 would move the signature.
        assertEquals("577243e4e7081b14dc423a6f6922ab1dea368a94e3f4eec2be519adb03c6e9ae",
                     sha256Hex(GroupLiveSignature.packet(new byte[4], 0x0000_0001_0000_0001L, pattern)));

        final GroupLiveSignature.Signed read = GroupLiveSignature.read(basic, basic.length);
        assertNotNull(read);
        assertEquals("deadbeef", read.messageIdHex);
        assertEquals(1_754_870_400L, read.ts);
        assertArrayEquals(pattern, read.sig);

        // Another length, version or id is no signature to keep; one of another length goes nowhere else either.
        assertNull(GroupLiveSignature.read(Arrays.copyOf(basic, 83), 83));
        assertNull(GroupLiveSignature.read(Arrays.copyOf(basic, 85), 85));
        assertTrue(GroupLiveSignature.isLiveSignature(Arrays.copyOf(basic, 85), 85));
        final byte[] v1 = basic.clone();
        v1[6] = 0x01;
        assertNull(GroupLiveSignature.read(v1, v1.length));
        assertFalse(GroupLiveSignature.isLiveSignature(v1, v1.length));
        final byte[] file = basic.clone();
        file[7] = 0x52;
        assertNull(GroupLiveSignature.read(file, file.length));
        assertFalse(GroupLiveSignature.isLiveSignature(file, file.length));
        // Never a short packet.
        assertNull(GroupLiveSignature.packet(new byte[3], TS, pattern));
        assertNull(GroupLiveSignature.packet(new byte[4], TS, new byte[63]));
        assertNull(GroupLiveSignature.packet(new byte[4], TS, null));
    }

    @Test
    public void a_text_of_ours_goes_with_the_signature_of_its_words_its_id_and_its_time()
    {
        GroupLiveSignature.afterText(GROUP, ID & 0xffffffffL, TS * 1000L + 731L, WORDS);
        assertEquals(1, sent.size());
        final GroupLiveSignature.Signed s = GroupLiveSignature.read(sent.get(0), sent.get(0).length);
        assertNotNull(s);
        assertEquals(hexId(ID), s.messageIdHex);
        // The time its own row holds, in whole seconds: the one its own 02 02 carries.
        assertEquals(TS, s.ts);
        assertTrue(jdkVerify(raw(selfPair), preimage(SELF, ID, TS, WORDS), s.sig));
        assertFalse(jdkVerify(raw(selfPair), preimage(SELF, ID, TS, EDIT), s.sig));

        // A part toxcore did not take, or one that waits for the group, sends none: its own goes when it goes.
        GroupLiveSignature.afterText(GROUP, 0L, TS * 1000L, WORDS);
        GroupLiveSignature.afterText(GROUP, -3L, TS * 1000L, WORDS);
        GroupLiveSignature.afterText(GROUP, ID, TS * 1000L, null);
        // Nor a group that is not there.
        GroupLiveSignature.afterText(OTHER, ID, TS * 1000L, WORDS);
        assertEquals(1, sent.size());
    }

    @Test
    public void an_edit_of_ours_signs_the_new_words_under_the_same_id_and_time()
    {
        final GroupMessage ours = text(SELF, ID, EDIT);
        ours.direction = 1;
        ours.sent_timestamp = TS * 1000L + 999L;
        GroupLiveSignature.afterEdit(ours);
        assertEquals(1, sent.size());
        final GroupLiveSignature.Signed s = GroupLiveSignature.read(sent.get(0), sent.get(0).length);
        assertNotNull(s);
        assertEquals(hexId(ID), s.messageIdHex);
        assertEquals(TS, s.ts);
        assertTrue(jdkVerify(raw(selfPair), preimage(SELF, ID, TS, EDIT), s.sig));

        // None for a text that waits for its id, a private one, or a member's.
        final GroupMessage waiting = text(SELF, ID, EDIT);
        waiting.direction = 1;
        waiting.message_id_tox = HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX;
        GroupLiveSignature.afterEdit(waiting);
        final GroupMessage secret = text(SELF, ID, EDIT);
        secret.direction = 1;
        secret.private_message = 1;
        GroupLiveSignature.afterEdit(secret);
        GroupLiveSignature.afterEdit(text(AUTHOR, ID, EDIT));
        GroupLiveSignature.afterEdit(null);
        assertEquals(1, sent.size());
    }

    @Test
    public void a_signature_is_kept_only_over_the_words_of_that_members_text_with_a_key_this_device_knows()
    {
        final GroupMessage text = stored(text(AUTHOR, ID, WORDS));
        final byte[] good = jdkSign(authorPair, preimage(AUTHOR, ID, TS, WORDS));

        // A key this device never learned: nothing is kept, and nothing waits.
        take(AUTHOR, ID, TS, good, 0L);
        assertNull(text.author_sig);
        assertEquals(0, GroupLiveSignature.held());

        known.put(AUTHOR, raw(authorPair));
        // The signature of other words, or of these words at another time.
        take(AUTHOR, ID, TS, jdkSign(authorPair, preimage(AUTHOR, ID, TS, EDIT)), 0L);
        take(AUTHOR, ID, TS + 1L, good, 0L);
        // Another id.
        take(AUTHOR, ID + 1, TS, good, 0L);
        assertNull(text.author_sig);
        // Another member that sends the author's signature as its own: no text of its has the id, so it waits for
        // one, and the author's text keeps nothing.
        known.put(OTHER, raw(authorPair));
        take(OTHER, ID, TS, good, 0L);
        assertNull(text.author_sig);

        take(AUTHOR, ID, TS, good, 0L);
        assertEquals(TS, text.author_sig_ts);
        assertEquals(NgcHskStore.toHex(good), text.author_sig);

        // One more that verifies over its words takes its place.
        final byte[] again = jdkSign(authorPair, preimage(AUTHOR, ID, TS + 60L, WORDS));
        take(AUTHOR, ID, TS + 60L, again, 0L);
        assertEquals(TS + 60L, text.author_sig_ts);
        assertEquals(NgcHskStore.toHex(again), text.author_sig);

        // A private message takes none.
        final GroupMessage secret = stored(text(AUTHOR, ID + 2, WORDS));
        secret.private_message = 1;
        take(AUTHOR, ID + 2, TS, jdkSign(authorPair, preimage(AUTHOR, ID + 2, TS, WORDS)), 0L);
        assertNull(secret.author_sig);
    }

    @Test
    public void of_two_texts_under_one_id_only_the_one_with_the_signed_words_keeps_it()
    {
        known.put(AUTHOR, raw(authorPair));
        final GroupMessage relayed = stored(text(AUTHOR, ID, "Meet at the back door"));
        final GroupMessage live = stored(text(AUTHOR, ID, WORDS));
        take(AUTHOR, ID, TS, jdkSign(authorPair, preimage(AUTHOR, ID, TS, WORDS)), 0L);
        assertNull(relayed.author_sig);
        assertNotNull(live.author_sig);
    }

    @Test
    public void what_a_member_keeps_makes_the_authors_signed_copy_which_verifies_at_the_receiver()
    {
        known.put(AUTHOR, raw(authorPair));
        final GroupMessage text = stored(text(AUTHOR, ID, WORDS));
        take(AUTHOR, ID, TS, jdkSign(authorPair, preimage(AUTHOR, ID, TS, WORDS)), 0L);
        assertNotNull(text.author_sig);

        // The 02 02 a member that serves the row puts together of it (NgcSignedHistory.buildKeptSignedText, whose
        // name is the one of the 01 02: GroupRelayedHistoryTest).
        final byte[] name = Arrays.copyOf("Amina".getBytes(StandardCharsets.UTF_8), NgcHistSigParser.PEERNAME_SIZE);
        final byte[] copy = NgcHistSigParser.buildSignedText(NgcHskStore.fromHex(text.message_id_tox),
                                                             NgcHskStore.fromHex(text.tox_group_peer_pubkey),
                                                             text.author_sig_ts, name,
                                                             text.text.getBytes(StandardCharsets.UTF_8),
                                                             NgcHskStore.fromHex(text.author_sig));
        assertNotNull(copy);
        // The receiver reads it and checks it against the author's key, as NgcSignedHistory.handleIncomingSignedText.
        final NgcHistSigParser.SignedText st = NgcHistSigParser.parseSignedText(copy, copy.length);
        assertNotNull(st);
        assertTrue(jdkVerify(raw(authorPair), NgcHistSig.histSyncPreimage(NgcHskStore.fromHex(GROUP), st.authorPub,
                                                                          st.msgId, st.timestamp, st.textUtf8),
                             st.signature));
        assertFalse(jdkVerify(raw(selfPair), NgcHistSig.histSyncPreimage(NgcHskStore.fromHex(GROUP), st.authorPub,
                                                                           st.msgId, st.timestamp, st.textUtf8),
                              st.signature));
    }

    @Test
    public void a_signature_that_comes_before_its_text_waits_60_s_for_it()
    {
        known.put(AUTHOR, raw(authorPair));
        final long now = 1_000_000L;
        final byte[] good = jdkSign(authorPair, preimage(AUTHOR, ID, TS, WORDS));
        take(AUTHOR, ID, TS, good, now);
        assertEquals(1, GroupLiveSignature.held());

        // A text of other words under the id takes nothing, and the signature waits on for the author's.
        final GroupMessage forged = text(AUTHOR, ID, "Meet at the back door");
        GroupLiveSignature.beforeInsert(forged, now + 1_000L);
        assertNull(forged.author_sig);
        assertEquals(1, GroupLiveSignature.held());
        // Another member's text under the id takes nothing either.
        final GroupMessage others = text(OTHER, ID, WORDS);
        GroupLiveSignature.beforeInsert(others, now + 1_000L);
        assertNull(others.author_sig);

        final GroupMessage text = text(AUTHOR, ID, WORDS);
        GroupLiveSignature.beforeInsert(text, now + 59_000L);
        assertEquals(TS, text.author_sig_ts);
        assertEquals(NgcHskStore.toHex(good), text.author_sig);
        assertEquals(0, GroupLiveSignature.held());

        // After 60 s it is gone.
        take(AUTHOR, ID, TS, good, now);
        final GroupMessage late = text(AUTHOR, ID, WORDS);
        GroupLiveSignature.beforeInsert(late, now + 60_001L);
        assertNull(late.author_sig);
        assertEquals(0, GroupLiveSignature.held());

        // At most 64 wait in a group, and the oldest goes first.
        for (int i = 1; i <= 65; i++)
        {
            take(AUTHOR, ID + i, TS, jdkSign(authorPair, preimage(AUTHOR, ID + i, TS, WORDS)), now);
        }
        assertEquals(64, GroupLiveSignature.held());
        final GroupMessage oldest = text(AUTHOR, ID + 1, WORDS);
        GroupLiveSignature.beforeInsert(oldest, now + 1_000L);
        assertNull(oldest.author_sig);
        final GroupMessage newest = text(AUTHOR, ID + 65, WORDS);
        GroupLiveSignature.beforeInsert(newest, now + 1_000L);
        assertNotNull(newest.author_sig);
    }

    @Test
    public void it_is_wired_where_texts_go_and_come()
    {
        final String main = read(JAVA + "MainActivity.java");
        assertInOrder(bare(body(main, "static void android_tox_callback_group_custom_packet_cb_method(")),
                      "if(is_group_muted_or_kicked_peer(group_number,peer_id))",
                      "if(GroupLiveSignature.isLiveSignature(data,length)){GroupLiveSignature.onPacket(group_number,"
                      + "peer_id,data,length);return;}",
                      "if(routeNgcChunkedFileTransferPacket(");

        // Each text of ours, right after it went: from the field, from the queue, a caption with its file, a text with
        // none. KHANDAQ (task 50): each part of a message as it comes back from GroupWholeSend, the field's and a text
        // with no file by GroupWholeSend.sendText, the rest of a whole from the queue too.
        assertInOrder(bare(body(read(JAVA + "GroupMessageListActivity.java"), "public void send_message_onclick(")),
                      "GroupWholeSend.sendText(send_group_id,group_num,wire,messages,t,");
        // KHANDAQ (GRP-16): the words of each part as it goes, the block of its topic opening them.
        assertInOrder(body(bare(read(JAVA + "GroupWholeSend.java")),
                           "staticStopsendText(finalStringgroupId,finallonggroupNumber,finalStringtext,"
                           + "finalList<MessageSplitter.GroupCut>messages,finallongt,finalRowsrows,"
                           + "@NullablefinalStringtopic)"),
                      "send(groupId,groupNumber,words,()->true,true,(k,messageId)->{",
                      "GroupLiveSignature.afterText(groupId,messageId,sent,words.get(k));");
        final String helper = read(JAVA + "HelperGroup.java");
        assertInOrder(bare(body(helper, "private static void flush_pending_group_messages_pass(")),
                      "GroupWholeSend.sendRest(group_identifier,group_num,words,",
                      "(index,message_id)->pending_part_went(group_identifier,rest.get(index),",
                      "GroupWholeSend.send(group_identifier,group_num,parts,",
                      "(index,message_id)->pending_part_went(group_identifier,pending_msg,parts,block,index,"
                      + "message_id,map[0]),");
        assertInOrder(bare(body(helper, "private static void pending_part_went(")),
                      "if(!HelperFriend.is_group_text_send_success(message_id)){return;}",
                      "GroupLiveSignature.afterText(group_identifier,message_id,sent_timestamp,words);");
        final String preview = read(JAVA + "MediaSendPreviewHelper.java");
        assertInOrder(bare(body(preview, "private static void sendCaptionParts(")),
                      "HelperGroup.send_group_text_message_resilient(groupId,group_num,msg);",
                      "GroupLiveSignature.afterText(groupId,message_id,first_sent_timestamp+i,msg);");
        assertInOrder(bare(body(preview, "private static void sendGroupText(")),
                      "GroupWholeSend.sendText(groupId,group_num,text,messages,");
        // An edit of ours, once it went; one of theirs drops the signature of the old words.
        final String edit = read(JAVA + "HelperMessageEdit.java");
        assertInOrder(bare(body(edit, "static boolean sendOwnGroupEdit(")),
                      "MainActivity.tox_group_send_custom_packet(group_number,1,pkt,pkt.length);",
                      "if(HelperGroup.is_ngc_custom_packet_send_ok(res)){", "GroupLiveSignature.afterEdit(gm);");
        assertInOrder(bare(body(edit, "static void handleIncomingGroupEdit(")),
                      "finalbooleannewWords=!newText.equals(gm.text);", "if(newWords){update.author_sig_ts(0)"
                                                                         + ".author_sig(null);}update.execute();");
        // A text of a member, stored: one that came first.
        assertInOrder(bare(body(helper, "static long insert_into_group_message_db(")),
                      "GroupLiveSignature.beforeInsert(m,System.currentTimeMillis());",
                      "longrow_id=orma.insertIntoGroupMessage(m);");
        // Served: the signed copy right before the unsigned one, in the serve and in a new member's session, for
        // every text, a member's too.
        assertInOrder(bare(helper), "NgcSignedHistory.sendSignedTextTo(group_identifier,peer_pubkey,gm)",
                      "if(send_ngch_syncmsg(group_identifier,peer_pubkey,gm))");
        assertTrue(bare(body(read(JAVA + "NewMemberHistoryServer.java"), "private static void serve(")).contains(
                "caseNewMemberHistory.FORM_TEXT:pause(50,50);NgcSignedHistory.sendSignedTextTo(groupId,asker,gm);"
                + "ok=HelperGroup.send_ngch_syncmsg(groupId,asker,gm);"));
        final String signed = bare(body(read(JAVA + "NgcSignedHistory.java"), "static int sendSignedTextTo("));
        assertInOrder(signed, "if(m!=null&&m.direction==1){", "packet=buildSignedText(groupIdentifier,m,selfToxPub);",
                      "else{packet=buildKeptSignedText(m);}");
    }

    // ---- values ----

    private void take(final String from, final int id, final long ts, final byte[] sig, final long nowMs)
    {
        final byte[] packet = GroupLiveSignature.packet(ByteBuffer.allocate(4).putInt(id).array(), ts, sig);
        assertNotNull(packet);
        GroupLiveSignature.take(GROUP, from, GroupLiveSignature.read(packet, packet.length), nowMs);
    }

    private static GroupMessage stored(final GroupMessage m)
    {
        STORED.add(m);
        return m;
    }

    private static GroupMessage text(final String author, final int id, final String words)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = GROUP;
        m.tox_group_peer_pubkey = author;
        m.direction = 0;
        m.private_message = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.message_id_tox = hexId(id);
        m.text = words;
        m.sent_timestamp = TS * 1000L;
        m.rcvd_timestamp = m.sent_timestamp;
        return m;
    }

    private static byte[] preimage(final String author, final int id, final long ts, final String words)
    {
        return NgcHistSig.histSyncPreimage(NgcHskStore.fromHex(GROUP), NgcHskStore.fromHex(author),
                                           ByteBuffer.allocate(4).putInt(id).array(), ts,
                                           words.getBytes(StandardCharsets.UTF_8));
    }

    private static String hexId(final int id)
    {
        return String.format(Locale.ROOT, "%08x", id);
    }

    private static String sha256Hex(final byte[] data) throws Exception
    {
        return NgcHskStore.toHex(MessageDigest.getInstance("SHA-256").digest(data));
    }

    /** The 32 bytes of a JDK Ed25519 public key, as libsodium and the wire hold it. */
    private static byte[] raw(final KeyPair pair)
    {
        final byte[] encoded = pair.getPublic().getEncoded();
        return Arrays.copyOfRange(encoded, encoded.length - 32, encoded.length);
    }

    private static byte[] jdkSign(final KeyPair pair, final byte[] message)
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

    private static boolean jdkVerify(final byte[] rawPublicKey, final byte[] message, final byte[] signature)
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
