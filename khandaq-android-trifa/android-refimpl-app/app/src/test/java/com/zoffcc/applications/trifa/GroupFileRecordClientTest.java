package com.zoffcc.applications.trifa;

import android.database.sqlite.SQLiteDatabase;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.AUTHOR;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.GROUP;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.OTHER;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.PHOTO_TAIL;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.SELF;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.VIDEO_TAIL;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.hex;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.jdkSign;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.jdkVerify;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.raw;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.sha256;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.utf8;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NONE;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 41, DESIGN-ngc-signed-history-sync.md section 12 rule 5): a member takes a record of a file (02 53). A
 * record is a row of the history before its bytes, its author's only when its signature proves it or its author sent
 * it, within the windows of a 01 03; one that does not verify is dropped, and a file whose id is here gets no second
 * row. A 01 03 after it fills its row, a preview gives it its picture, and its author's own BEGIN names it.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GroupFileRecordClientTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final long TS = 1_766_400_000L;
    private static final long NOW_MS = TS * 1000L + 10_000L;
    private static final byte[] AUTHOR_NAME = utf8("Member 1");
    private static final long CHUNKED = 400_000L;
    private static final long GROUP_NUMBER = 3L;
    /** A file of one packet: its 01 03 brings it whole. */
    private static final long ONE_PACKET = 30_000L;
    private static final String GROUP_2 = "d4d4d4d4d4d4d4d4d4d4d4d4d4d4d4d4d4d4d4d4d4d4d4d4d4d4d4d4d4d40228";
    /** KHANDAQ (GRP-28): a member no catch-up of this device asked. */
    private static final String NOT_ASKED = "D5".repeat(32);

    private KeyPair authorPair;
    private KeyPair otherPair;
    private final Map<String, byte[]> known = new HashMap<>();
    private final Map<String, String> tails = new TreeMap<>();
    private FakeDevice device;
    /** File ids no other test had: what a BEGIN or a record says of a file's tail is kept for the run (BeginTail). */
    private final SecureRandom random = new SecureRandom();
    /** The rows the signature had drawn again, in order. */
    private final List<GroupMessage> redrawn = new ArrayList<>();
    /** The id of the next row of the history a test makes, one no other row has. */
    private long nextRowId = 10_000L;

    @Before
    public void setUp() throws Exception
    {
        final KeyPairGenerator generator = KeyPairGenerator.getInstance("Ed25519");
        authorPair = generator.generateKeyPair();
        otherPair = generator.generateKeyPair();
        GroupFileSignature.useForTest(new GroupFileSignature.Rows()
        {
            @Override
            public List<GroupMessage> theirFiles(final String groupId, final String senderKey, final String fileIdHex)
            {
                // The members' rows of the file here, of the member of senderKey or of any.
                final List<GroupMessage> out = new ArrayList<>();
                for (final GroupMessage m : device.rowsOf(groupId, fileIdHex))
                {
                    if (m.direction == 0 && (senderKey == null || senderKey.equalsIgnoreCase(m.tox_group_peer_pubkey)))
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
            }

            @Override
            public String completePath(final GroupMessage row)
            {
                return null;
            }

            @Override
            public void redraw(final GroupMessage row)
            {
                redrawn.add(row);
            }
        }, new GroupFileSignature.Keys()
        {
            @Override
            public String ours(final String groupId)
            {
                return SELF;
            }

            @Override
            public byte[] sign(final String groupId, final byte[] preimage)
            {
                return null;
            }

            @Override
            public byte[] oursHsk(final String groupId)
            {
                return null;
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
                return null;
            }

            @Override
            public boolean hasHash(final String path, final byte[] expected)
            {
                return false;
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
        device = new FakeDevice();
        GroupFileRecordClient.useForTest(device);
        known.put(AUTHOR, raw(authorPair));
        known.put(OTHER, raw(otherPair));
    }

    @After
    public void tearDown()
    {
        GroupFileSignature.useForTest(null, null, null, null);
        GroupFileTails.useForTest(null);
        GroupFileRecordClient.useForTest(null);
        GroupFileSources.clearForTest();
        GroupFileHolderServe.useForTest(null);
        GroupFileRecordServer.useForTest(null);
        NgcHistoryCatchUpClient.useForTest(null);
    }

    // =============================================================================================
    // A new row
    // =============================================================================================

    @Test
    public void a_signed_record_its_authors_key_proves_is_a_row_of_its_author_before_its_bytes()
    {
        final Made photo = signed(AUTHOR, authorPair, "photo.jpg", CHUNKED, PHOTO_TAIL, TS);
        assertEquals(GroupFileRecordClient.STORED, take(OTHER, photo.record));

        assertEquals(1, device.rows.size());
        final GroupMessage m = device.rows.get(0);
        assertEquals(0, m.direction);
        assertEquals(TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value, m.TRIFA_MESSAGE_TYPE);
        assertTrue(m.was_synced);
        assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS.value, m.TRIFA_SYNC_TYPE);
        assertEquals(AUTHOR, m.tox_group_peer_pubkey);
        // It came in the serve of the member that relayed it (docs/AUTO-DELETE.md 8.1, section 11).
        assertEquals(OTHER, m.tox_group_peer_pubkey_syncer_01);
        assertEquals(photo.fileIdHex, m.msg_id_hash);
        assertEquals(GROUP.toLowerCase(Locale.ROOT), m.group_identifier);
        assertEquals(CHUNKED, m.filesize);
        assertEquals("photo.jpg", m.file_name_came);
        assertEquals("kept-photo.jpg", m.file_name);
        assertEquals(m.path_name + m.file_name, m.filename_fullpath);
        assertTrue(m.path_name.endsWith("/" + GROUP.toLowerCase(Locale.ROOT) + "/"));
        assertEquals("photo.jpg|" + CHUNKED, m.text);
        // Dated by its time, never later than it came.
        assertEquals(TS * 1000L, m.sent_timestamp);
        assertEquals(NOW_MS, m.rcvd_timestamp);
        // The name this device knows its author by, else the one the record says.
        assertEquals("known:Member 1", m.tox_group_peername);
        assertEquals(2, m.tox_group_peer_role);
        assertTrue(m.is_new);
        assertFalse(m.read);
        // It keeps its author's signature, which a 01 03 or the bytes of its author are checked against.
        assertEquals(TS, m.file_sig_ts);
        assertEquals(hex(photo.sha256), m.file_sha256);
        assertEquals(hex(photo.sig), m.file_sig);
        assertEquals(hex(sha256(PHOTO_TAIL)), m.file_tail_sha256);
        // An empty file at its place, so no other file takes its name.
        assertEquals(Collections.singletonList(m), device.placed);
        // Drawn with its tail, and the tail its signature covers kept for its own serve.
        final BeginTail.Tail tail = BeginTail.theirs(photo.fileIdHex);
        assertNotNull(tail);
        assertSame(LargeFileRules.TheirFileKind.PHOTO, tail.kind);
        assertArrayEquals(PHOTO_TAIL, GroupFileTails.get(GROUP, photo.fileIdHex));
        // Told as a fresh file of the history is; its bytes are asked of its author.
        assertEquals(Collections.singletonList(m), device.told);
        assertEquals(Collections.singletonList(m), device.fetched);
        assertEquals(Collections.singletonList(PHOTO_TAIL.length), device.booked);
    }

    @Test
    public void the_signature_of_a_record_whose_tail_is_withheld_proves_it_too()
    {
        final Made video = withheld(signed(AUTHOR, authorPair, "clip.mp4", 5_000_000L, VIDEO_TAIL, TS));
        assertEquals(0, video.record.tail.length);
        assertEquals(GroupFileRecordClient.STORED, take(OTHER, video.record));
        final GroupMessage m = device.rows.get(0);
        assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS.value, m.TRIFA_SYNC_TYPE);
        assertEquals(hex(sha256(VIDEO_TAIL)), m.file_tail_sha256);
        // No tail came: none drawn, none kept, none booked.
        assertNull(BeginTail.theirs(video.fileIdHex));
        assertTrue(tails.isEmpty());
        assertEquals(Collections.singletonList(0), device.booked);
    }

    @Test
    public void a_record_whose_signature_does_not_verify_is_dropped()
    {
        // Signed with another key than the one of its author this device learned live.
        final Made forged = signed(AUTHOR, otherPair, "photo.jpg", CHUNKED, PHOTO_TAIL, TS);
        assertEquals(GroupFileRecordClient.DROPPED, take(OTHER, forged.record));
        // Of its own author, too: the author's key is known, the signature has to hold.
        assertEquals(GroupFileRecordClient.DROPPED, take(AUTHOR, forged.record));
        assertTrue(device.rows.isEmpty());
        assertTrue(device.told.isEmpty());
        assertNull(BeginTail.theirs(forged.fileIdHex));
    }

    @Test
    public void an_unproved_record_is_nobodys_unless_its_author_sent_it_and_a_row_nobodys_tells_nothing()
    {
        // Unsigned, relayed by another member: nobody's, and it tells of nothing.
        final Made relayed = unsigned(AUTHOR, "notes.pdf", 900_000L, TS);
        assertEquals(GroupFileRecordClient.STORED, take(OTHER, relayed.record));
        final GroupMessage nobodys = device.rows.get(0);
        assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value, nobodys.TRIFA_SYNC_TYPE);
        assertNull(nobodys.file_sha256);
        assertNull(nobodys.file_sig);
        assertEquals(0L, nobodys.file_sig_ts);
        assertTrue(device.told.isEmpty());
        // Unsigned, from its author: the group says who sent it.
        final Made own = unsigned(AUTHOR, "own.pdf", 900_000L, TS);
        assertEquals(GroupFileRecordClient.STORED, take(AUTHOR, own.record));
        assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS.value, device.rows.get(1).TRIFA_SYNC_TYPE);
        assertEquals(Collections.singletonList(device.rows.get(1)), device.told);
        // Signed by a member whose key this device has not learned: proves nothing, and nothing of it is kept.
        known.remove(AUTHOR);
        final Made unknownKey = signed(AUTHOR, authorPair, "c.jpg", CHUNKED, PHOTO_TAIL, TS);
        assertEquals(GroupFileRecordClient.STORED, take(OTHER, unknownKey.record));
        final GroupMessage unproved = device.rows.get(2);
        assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value, unproved.TRIFA_SYNC_TYPE);
        assertNull(unproved.file_sig);
        assertNull(GroupFileTails.get(GROUP, unknownKey.fileIdHex));
        // Drawn with its tail all the same (docs/LARGE-FILES.md section 11.3).
        assertNotNull(BeginTail.theirs(unknownKey.fileIdHex));
        assertEquals(1, device.told.size());
    }

    @Test
    public void the_130_minutes_take_a_record_within_200_minutes_and_5_ahead()
    {
        final long now = NOW_MS / 1000L;
        assertEquals(GroupFileRecordClient.STORED,
                     take(OTHER, unsigned(AUTHOR, "a.pdf", 900_000L, now - 200L * 60L).record));
        assertEquals(GroupFileRecordClient.DROPPED,
                     take(OTHER, unsigned(AUTHOR, "b.pdf", 900_000L, now - 200L * 60L - 1L).record));
        assertEquals(GroupFileRecordClient.STORED,
                     take(OTHER, unsigned(AUTHOR, "c.pdf", 900_000L, now + 5L * 60L).record));
        assertEquals(GroupFileRecordClient.DROPPED,
                     take(OTHER, unsigned(AUTHOR, "d.pdf", 900_000L, now + 5L * 60L + 1L).record));
        // Ahead of our clock: dated when it came.
        assertEquals(NOW_MS, device.rows.get(1).sent_timestamp);
        // Not in a group that is not public (rule 38 of the history for new members).
        device.takesRecent = false;
        assertEquals(GroupFileRecordClient.DROPPED, take(OTHER, unsigned(AUTHOR, "e.pdf", 900_000L, now).record));
        assertEquals(2, device.rows.size());
    }

    /**
     * KHANDAQ (docs/NETWORK.md C6 rule 38): a record of the long catch-up, older than 200 minutes, is taken back to 24
     * hours and 5 minutes when it is signed and verifies, and tells of nothing; any other is dropped.
     */
    @Test
    public void the_long_catch_up_takes_a_record_back_to_a_day_only_when_its_signature_proves_it()
    {
        final long now = NOW_MS / 1000L;
        final long day = 24L * 3_600L;
        assertEquals(GroupFileRecordClient.STORED,
                     take(OTHER, signed(AUTHOR, authorPair, "a.jpg", CHUNKED, PHOTO_TAIL,
                                        now - 200L * 60L - 1L).record));
        assertEquals(GroupFileRecordClient.STORED,
                     take(OTHER, signed(AUTHOR, authorPair, "b.jpg", CHUNKED, PHOTO_TAIL,
                                        now - day - 5L * 60L).record));
        assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS.value, device.rows.get(0).TRIFA_SYNC_TYPE);
        assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS.value, device.rows.get(1).TRIFA_SYNC_TYPE);
        assertTrue(device.told.isEmpty());
        // A second more, signed or not: dropped.
        assertEquals(GroupFileRecordClient.DROPPED,
                     take(OTHER, signed(AUTHOR, authorPair, "c.jpg", CHUNKED, PHOTO_TAIL, now - day - 301L).record));
        // Unsigned, or signed with another key than the author's: the 200 minutes.
        assertEquals(GroupFileRecordClient.DROPPED,
                     take(OTHER, unsigned(AUTHOR, "d.pdf", 900_000L, now - 200L * 60L - 1L).record));
        assertEquals(GroupFileRecordClient.DROPPED,
                     take(OTHER, signed(AUTHOR, otherPair, "e.jpg", CHUNKED, PHOTO_TAIL, now - 4L * 3_600L).record));
        // Signed by a member whose key this device has not learned: nothing proves it.
        known.remove(AUTHOR);
        assertEquals(GroupFileRecordClient.DROPPED,
                     take(OTHER, signed(AUTHOR, authorPair, "f.jpg", CHUNKED, PHOTO_TAIL, now - 4L * 3_600L).record));
        assertEquals(2, device.rows.size());
        // A new member's session keeps its own window and rules: its record needs no proof for its age.
        device.session = NewMemberHistory.ACCEPT_SESSION;
        assertEquals(GroupFileRecordClient.STORED,
                     take(OTHER, unsigned(AUTHOR, "g.pdf", 900_000L, now - 4L * 3_600L).record));
    }

    /**
     * KHANDAQ (docs/NETWORK.md C6 rule 35): a record that verifies tells the catch-up from whom it came and how old it
     * is, stored or already here, whatever its age; one that does not verify tells nothing.
     */
    @Test
    public void a_record_that_verifies_tells_the_catch_up_its_sender_and_its_age()
    {
        final long now = NOW_MS / 1000L;
        final Made made = signed(AUTHOR, authorPair, "a.jpg", CHUNKED, PHOTO_TAIL, now - 3L * 3_600L);
        assertEquals(GroupFileRecordClient.STORED, take(OTHER, made.record));
        // The same record again, its row here.
        assertEquals(GroupFileRecordClient.HELD, take(OTHER, made.record));
        assertEquals(GroupFileRecordClient.STORED,
                     take(AUTHOR, signed(AUTHOR, authorPair, "b.jpg", CHUNKED, PHOTO_TAIL, now - 60L).record));
        assertEquals(Arrays.asList(OTHER + " " + 3L * 3_600L, OTHER + " " + 3L * 3_600L, AUTHOR + " 60"),
                     device.proved);
        assertEquals(GroupFileRecordClient.STORED,
                     take(OTHER, unsigned(AUTHOR, "c.pdf", 900_000L, now - 60L).record));
        assertEquals(GroupFileRecordClient.DROPPED,
                     take(OTHER, signed(AUTHOR, otherPair, "d.jpg", CHUNKED, PHOTO_TAIL, now - 60L).record));
        assertEquals(3, device.proved.size());
    }

    /**
     * KHANDAQ (GRP-28, docs/NETWORK.md rule 74, DESIGN-ngc-signed-history-sync.md section 12 rule 5): in a private
     * group a record is taken only signed and verified, from a member its long catch-up asked while that member's 60 s
     * are open, its ts from since to 5 minutes ahead, against the budget of a run, as the private-record-take cases
     * say. The catch-up and its windows are the client's own (NgcHistoryCatchUpClient).
     */
    @Test
    public void a_private_group_takes_a_record_as_the_private_record_take_cases_say()
    {
        final long now = NOW_MS / 1000L;
        final long day = 24L * 3_600L;
        askedPrivately(10L);
        assertEquals("private-take-record", GroupFileRecordClient.STORED,
                     take(OTHER, signed(AUTHOR, authorPair, "a.jpg", CHUNKED, PHOTO_TAIL, now - 3L * 3_600L).record));
        assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS.value, device.rows.get(0).TRIFA_SYNC_TYPE);
        assertTrue(device.told.isEmpty());
        askedPrivately(10L);
        assertEquals("private-record-take-fresh", GroupFileRecordClient.STORED,
                     take(OTHER, signed(AUTHOR, authorPair, "b.jpg", CHUNKED, PHOTO_TAIL, now - 10L * 60L).record));
        // Unsigned, whatever its age; signed with another key; signed by an author whose key it has not learned.
        askedPrivately(10L);
        assertEquals("private-record-take-unproved", GroupFileRecordClient.DROPPED,
                     take(OTHER, unsigned(AUTHOR, "c.pdf", 900_000L, now - 3L * 3_600L).record));
        assertEquals(GroupFileRecordClient.DROPPED, take(OTHER, unsigned(AUTHOR, "d.pdf", 900_000L, now - 60L).record));
        assertEquals(GroupFileRecordClient.DROPPED,
                     take(OTHER, signed(AUTHOR, otherPair, "e.jpg", CHUNKED, PHOTO_TAIL, now - 60L).record));
        known.remove(AUTHOR);
        assertEquals(GroupFileRecordClient.DROPPED,
                     take(OTHER, signed(AUTHOR, authorPair, "f.jpg", CHUNKED, PHOTO_TAIL, now - 60L).record));
        known.put(AUTHOR, raw(authorPair));
        assertEquals("private-record-take-not-asked", GroupFileRecordClient.DROPPED,
                     take(NOT_ASKED, signed(AUTHOR, authorPair, "g.jpg", CHUNKED, PHOTO_TAIL, now - 3L * 3_600L)
                             .record));
        askedPrivately(61L);
        assertEquals("private-record-take-after-60-s", GroupFileRecordClient.DROPPED,
                     take(OTHER, signed(AUTHOR, authorPair, "h.jpg", CHUNKED, PHOTO_TAIL, now - 3L * 3_600L).record));
        askedPrivately(10L);
        assertEquals("private-record-take-before-since", GroupFileRecordClient.DROPPED,
                     take(OTHER, signed(AUTHOR, authorPair, "i.jpg", CHUNKED, PHOTO_TAIL, now - day - 1L).record));
        // From since on, to 5 minutes ahead of the clock.
        assertEquals(GroupFileRecordClient.STORED,
                     take(OTHER, signed(AUTHOR, authorPair, "j.jpg", CHUNKED, PHOTO_TAIL, now - day).record));
        assertEquals(GroupFileRecordClient.STORED,
                     take(OTHER, signed(AUTHOR, authorPair, "k.jpg", CHUNKED, PHOTO_TAIL, now + 5L * 60L).record));
        assertEquals(GroupFileRecordClient.DROPPED,
                     take(OTHER, signed(AUTHOR, authorPair, "l.jpg", CHUNKED, PHOTO_TAIL, now + 5L * 60L + 1L)
                             .record));
        // Against the budget of a run, and only as a row of this day (NewMemberHistoryClient.accept).
        device.fits = false;
        assertEquals(GroupFileRecordClient.DROPPED,
                     take(OTHER, signed(AUTHOR, authorPair, "m.jpg", CHUNKED, PHOTO_TAIL, now - 3L * 3_600L).record));
        device.fits = true;
        device.session = NewMemberHistory.ACCEPT_DROP;
        assertEquals(GroupFileRecordClient.DROPPED,
                     take(OTHER, signed(AUTHOR, authorPair, "n.jpg", CHUNKED, PHOTO_TAIL, now - 3L * 3_600L).record));
        assertEquals(4, device.rows.size());
    }

    /**
     * KHANDAQ (GRP-28, docs/NETWORK.md rule 74): a record of a private group's long catch-up that verifies, stored or
     * naming a row already here, keeps its member's 60 s open and ends the catch-up that asked it, as a text of it
     * does; one that does not verify keeps nothing open.
     */
    @Test
    public void a_private_record_that_verifies_stored_or_here_keeps_its_members_60_s_open_and_ends_the_catch_up()
    {
        final long now = NOW_MS / 1000L;
        final NgcHistoryCatchUpTest.Phone phone = askedPrivately(50L);
        final Made first = signed(AUTHOR, authorPair, "a.jpg", CHUNKED, PHOTO_TAIL, now - 3L * 3_600L);
        assertEquals(GroupFileRecordClient.STORED, takeAt(phone, OTHER, first.record, NOW_MS));
        phone.runUntil(NOW_MS);
        assertEquals(Collections.singletonList("answered"), phone.ended);
        // 100 s after the request, 50 s after the record taken.
        assertEquals(GroupFileRecordClient.STORED,
                     takeAt(phone, OTHER, signed(AUTHOR, authorPair, "b.jpg", CHUNKED, PHOTO_TAIL, now - 7_200L).record,
                            NOW_MS + 50_000L));
        // The first again, its row here.
        assertEquals(GroupFileRecordClient.HELD, takeAt(phone, OTHER, first.record, NOW_MS + 100_000L));
        assertEquals(GroupFileRecordClient.STORED,
                     takeAt(phone, OTHER, signed(AUTHOR, authorPair, "c.jpg", CHUNKED, PHOTO_TAIL, now - 3_600L).record,
                            NOW_MS + 150_000L));
        assertEquals(Arrays.asList(OTHER, OTHER, OTHER, OTHER), device.privateCame);
        // An unsigned one 50 s on is dropped and keeps nothing open: 61 s after the last that verified, none comes.
        assertEquals(GroupFileRecordClient.DROPPED,
                     takeAt(phone, OTHER, unsigned(AUTHOR, "d.pdf", 900_000L, now - 3_600L).record, NOW_MS + 200_000L));
        assertEquals(GroupFileRecordClient.DROPPED,
                     takeAt(phone, OTHER, signed(AUTHOR, authorPair, "e.jpg", CHUNKED, PHOTO_TAIL, now - 3_600L).record,
                            NOW_MS + 211_000L));
        assertEquals(4, device.privateCame.size());
        assertEquals(3, device.rows.size());
        assertEquals(Collections.singletonList("answered"), phone.ended);
    }

    /**
     * KHANDAQ (GRP-28, docs/NETWORK.md rule 74): from its since on, whatever its age: a catch-up that the records it
     * takes keep open for more than 5 minutes takes one written at its since, by then older than the day and 5
     * minutes past which a record of no catch-up is dropped.
     */
    @Test
    public void a_private_record_of_the_since_of_its_catch_up_is_taken_past_a_day_and_5_minutes()
    {
        final long now = NOW_MS / 1000L;
        final NgcHistoryCatchUpTest.Phone phone = askedPrivately(10L);
        for (int i = 0; i <= 6; i++)
        {
            assertEquals(GroupFileRecordClient.STORED,
                         takeAt(phone, OTHER, signed(AUTHOR, authorPair, "r" + i + ".jpg", CHUNKED, PHOTO_TAIL,
                                                     now - 3_600L).record, NOW_MS + i * 50_000L));
        }
        // 350 s on, 50 s after the last one taken: one of its since, a day and 350 s old.
        assertEquals(GroupFileRecordClient.STORED,
                     takeAt(phone, OTHER, signed(AUTHOR, authorPair, "since.jpg", CHUNKED, PHOTO_TAIL,
                                                 now - 24L * 3_600L).record, NOW_MS + 350_000L));
        assertEquals(8, device.rows.size());
        assertEquals(8, device.privateCame.size());
    }

    /** KHANDAQ (GRP-28, docs/NETWORK.md rule 74): the app's device takes them through the client's own catch-up. */
    @Test
    public void a_record_of_a_private_group_is_weighed_by_the_clients_own_catch_up()
    {
        final String records = read(JAVA + "GroupFileRecordClient.java");
        assertEquals("{returnNgcHistoryPrivacy.isPrivate(groupNumber)&&NgcHistoryCatchUpClient.takesPrivate(groupId,"
                     + "senderKey,tsSeconds);}", bare(body(records, "public boolean takesPrivate(")));
        assertEquals("{NgcHistoryCatchUpClient.privateRowCame(groupId,senderKey);}",
                     bare(body(records, "public void privateRowCame(")));
    }

    @Test
    public void a_new_members_session_takes_its_records_whatever_their_age_read_and_quiet_up_to_64()
    {
        device.session = NewMemberHistory.ACCEPT_SESSION;
        final Made old = signed(AUTHOR, authorPair, "old.jpg", CHUNKED, PHOTO_TAIL, TS - 5L * 86_400L);
        assertEquals(GroupFileRecordClient.STORED, take(OTHER, old.record));
        final GroupMessage m = device.rows.get(0);
        assertTrue(m.read);
        assertFalse(m.is_new);
        assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS.value, m.TRIFA_SYNC_TYPE);
        // No notification, no budget of a run, no fetch of its bytes by itself.
        assertTrue(device.told.isEmpty());
        assertTrue(device.booked.isEmpty());
        assertTrue(device.fetched.isEmpty());
        assertEquals(1, device.sessionRecords);
        // Past the 64 of a serve.
        device.sessionTakes = false;
        assertEquals(GroupFileRecordClient.DROPPED, take(OTHER, unsigned(AUTHOR, "x.pdf", 900_000L, TS).record));
        // Outside its window.
        device.sessionTakes = true;
        device.session = NewMemberHistory.ACCEPT_DROP;
        assertEquals(GroupFileRecordClient.DROPPED, take(OTHER, unsigned(AUTHOR, "y.pdf", 900_000L, TS).record));
        assertEquals(1, device.rows.size());
        // A group that is not public takes the rows of its session.
        device.session = NewMemberHistory.ACCEPT_SESSION;
        device.takesRecent = false;
        assertEquals(GroupFileRecordClient.DROPPED, take(OTHER, unsigned(AUTHOR, "z.pdf", 900_000L, TS).record));
        assertEquals(1, device.rows.size());
    }

    @Test
    public void a_record_of_our_own_key_of_a_member_muted_here_of_a_file_deleted_here_or_of_no_v1_size_is_dropped()
    {
        assertEquals(GroupFileRecordClient.DROPPED, take(OTHER, unsigned(SELF, "mine.pdf", 900_000L, TS).record));
        device.ourKey = null;
        assertEquals(GroupFileRecordClient.DROPPED, take(OTHER, unsigned(AUTHOR, "who.pdf", 900_000L, TS).record));
        device.ourKey = SELF;
        device.muted.add(AUTHOR);
        assertEquals(GroupFileRecordClient.DROPPED, take(OTHER, unsigned(AUTHOR, "muted.pdf", 900_000L, TS).record));
        device.muted.clear();
        final Made deleted = unsigned(AUTHOR, "gone.pdf", 900_000L, TS);
        device.deleted.add(deleted.fileIdHex);
        assertEquals(GroupFileRecordClient.DROPPED, take(OTHER, deleted.record));
        assertEquals(GroupFileRecordClient.DROPPED, take(OTHER, unsigned(AUTHOR, "zero.pdf", 0L, TS).record));
        assertEquals(GroupFileRecordClient.DROPPED,
                     take(OTHER, unsigned(AUTHOR, "big.mp4", TRIFAGlobals.KHANDAQ_V1_FILE_TRANSFER_BYTES + 1L,
                                          TS).record));
        assertEquals(GroupFileRecordClient.STORED,
                     take(OTHER, unsigned(AUTHOR, "max.mp4", TRIFAGlobals.KHANDAQ_V1_FILE_TRANSFER_BYTES, TS).record));
        assertEquals(1, device.rows.size());
    }

    /**
     * KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 36): nor a record of a file that an entry of the group's
     * moderation keeps out, asked by its author's key, its id and the time its author's app wrote for it.
     */
    @Test
    public void a_record_of_a_file_that_the_groups_moderation_keeps_out_is_dropped()
    {
        final Made out = unsigned(AUTHOR, "out.pdf", 900_000L, TS);
        device.keptOut.add(out.fileIdHex);
        assertEquals(GroupFileRecordClient.DROPPED, take(OTHER, out.record));
        assertTrue(device.rows.isEmpty());
        assertEquals(Collections.singletonList(AUTHOR.toUpperCase(Locale.ROOT) + " " + out.fileIdHex + " " + TS),
                     device.moderationAsked);
        assertEquals(GroupFileRecordClient.STORED, take(OTHER, unsigned(AUTHOR, "in.pdf", 900_000L, TS).record));
        assertEquals(1, device.rows.size());
    }

    @Test
    public void the_budget_of_a_run_bounds_records_by_their_tails()
    {
        device.fits = false;
        assertEquals(GroupFileRecordClient.DROPPED,
                     take(OTHER, signed(AUTHOR, authorPair, "p.jpg", CHUNKED, PHOTO_TAIL, TS).record));
        assertTrue(device.rows.isEmpty());
        assertTrue(device.booked.isEmpty());
        // A row the database refuses books nothing and tells nothing.
        device.fits = true;
        device.storeFails = true;
        assertEquals(GroupFileRecordClient.DROPPED,
                     take(OTHER, signed(AUTHOR, authorPair, "q.jpg", CHUNKED, PHOTO_TAIL, TS).record));
        assertTrue(device.booked.isEmpty());
        assertTrue(device.told.isEmpty());
    }

    @Test
    public void a_file_of_one_packet_waits_for_its_01_03_and_an_old_or_viewed_one_is_not_told()
    {
        final Made small = signed(AUTHOR, authorPair, "small.jpg", 20_000L, new byte[0], TS - 3600L);
        device.viewing = true;
        assertEquals(GroupFileRecordClient.STORED, take(OTHER, small.record));
        final GroupMessage m = device.rows.get(0);
        assertFalse(m.is_new);
        // An hour old: the backlog of a reconnect tells of nothing.
        assertTrue(device.told.isEmpty());
        assertTrue(device.fetched.isEmpty());
        assertNull(BeginTail.theirs(small.fileIdHex));
    }

    // =============================================================================================
    // No second row
    // =============================================================================================

    @Test
    public void a_file_whose_id_is_here_gets_no_second_row_and_a_proving_record_names_a_row_nobodys()
    {
        final Made photo = signed(AUTHOR, authorPair, "photo.jpg", CHUNKED, PHOTO_TAIL, TS);
        // Nobody's: an unsigned record of it came first.
        final Made first = unsigned(AUTHOR, "photo.jpg", CHUNKED, TS, photo.fileId);
        assertEquals(GroupFileRecordClient.STORED, take(OTHER, first.record));
        final GroupMessage row = device.rows.get(0);
        assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value, row.TRIFA_SYNC_TYPE);
        // An unproved record of it again: held.
        assertEquals(GroupFileRecordClient.HELD, take(OTHER, first.record));
        // Its signed record names it, with the signature, before its bytes.
        assertEquals(GroupFileRecordClient.NAMED, take(OTHER, photo.record));
        assertEquals(1, device.rows.size());
        assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS.value, row.TRIFA_SYNC_TYPE);
        assertEquals(hex(photo.sig), row.file_sig);
        assertEquals(hex(photo.sha256), row.file_sha256);
        assertEquals(Collections.singletonList(row), device.updated);
        assertArrayEquals(PHOTO_TAIL, GroupFileTails.get(GROUP, photo.fileIdHex));
        // Named once: a row of its author is held.
        assertEquals(GroupFileRecordClient.HELD, take(OTHER, photo.record));
    }

    /** KHANDAQ (task 41, DESIGN-ngc-signed-history-sync.md section 12 rule 6). */
    @Test
    public void a_proving_record_that_says_its_member_holds_the_file_makes_that_member_a_source()
    {
        final String holder = "C1".repeat(32);
        final Made photo = signed(AUTHOR, authorPair, "photo.jpg", CHUNKED, PHOTO_TAIL, TS);
        assertEquals(GroupFileRecordClient.STORED, take(OTHER, photo.record));
        final GroupMessage row = device.rows.get(0);
        // A record that does not say so: no source.
        assertEquals(GroupFileRecordClient.HELD, take(holder, photo.record));
        assertTrue(device.sourced.isEmpty());
        assertTrue(GroupFileSources.filesOf(GROUP, holder).isEmpty());
        // One that does: a source of the row here, which may be asked of it now.
        assertEquals(GroupFileRecordClient.HELD, take(holder, holding(photo).record));
        assertEquals(Collections.singletonList(row), device.sourced);
        assertEquals(Collections.singletonList(photo.fileIdHex), GroupFileSources.filesOf(GROUP, holder));
        assertEquals(AUTHOR, GroupFileSources.pick(row, key -> true, NOW_MS));

        // The record that makes a row and says so: its first source.
        final Made other = signed(AUTHOR, authorPair, "other.jpg", CHUNKED, PHOTO_TAIL, TS);
        assertEquals(GroupFileRecordClient.STORED, take(holder, holding(other).record));
        assertEquals(holder, GroupFileSources.pick(device.rows.get(1), key -> true, NOW_MS));
        assertEquals(1, device.sourced.size());
    }

    @Test
    public void a_proving_record_names_a_row_with_bytes_only_once_they_have_the_signed_hash()
    {
        final byte[] bytes = utf8("the photo itself");
        final Made photo = signed(AUTHOR, authorPair, "photo.jpg", CHUNKED, PHOTO_TAIL, TS, sha256(bytes));
        final GroupMessage good = theirRow(AUTHOR, photo.fileIdHex, "photo.jpg", CHUNKED,
                                           TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value);
        device.bytesHere.add(good.id);
        device.hashes.put(good.id, sha256(bytes));
        assertEquals(GroupFileRecordClient.NAMED, take(OTHER, photo.record));
        assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS.value, good.TRIFA_SYNC_TYPE);

        final Made other = signed(AUTHOR, authorPair, "photo.jpg", CHUNKED, PHOTO_TAIL, TS, sha256(bytes));
        final GroupMessage bad = theirRow(AUTHOR, other.fileIdHex, "photo.jpg", CHUNKED,
                                          TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value);
        device.bytesHere.add(bad.id);
        device.hashes.put(bad.id, sha256(utf8("other bytes")));
        take(OTHER, other.record);
        assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value, bad.TRIFA_SYNC_TYPE);
        assertNull(bad.file_sig);
    }

    @Test
    public void a_proving_record_names_no_row_of_another_author_size_or_name_and_no_live_row()
    {
        final Made photo = signed(AUTHOR, authorPair, "photo.jpg", CHUNKED, PHOTO_TAIL, TS);
        final GroupMessage otherAuthor = theirRow(OTHER, photo.fileIdHex, "photo.jpg", CHUNKED,
                                                  TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value);
        final GroupMessage otherSize = theirRow(AUTHOR, photo.fileIdHex, "photo.jpg", CHUNKED + 1L,
                                                TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value);
        final GroupMessage otherName = theirRow(AUTHOR, photo.fileIdHex, "other.jpg", CHUNKED,
                                                TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value);
        final GroupMessage live = theirRow(AUTHOR, photo.fileIdHex, "photo.jpg", CHUNKED, TRIFA_SYNC_TYPE_NONE.value);
        assertEquals(GroupFileRecordClient.HELD, take(OTHER, photo.record));
        for (GroupMessage g : new GroupMessage[]{otherAuthor, otherSize, otherName, live})
        {
            assertNull(g.file_sig);
        }
        assertEquals(TRIFA_SYNC_TYPE_NONE.value, live.TRIFA_SYNC_TYPE);
        assertTrue(device.updated.isEmpty());
        assertEquals(4, device.rows.size());
    }

    // =============================================================================================
    // What comes after a record
    // =============================================================================================

    @Test
    public void a_01_03_fills_the_row_of_its_record_by_the_rules_of_its_attribution()
    {
        final byte[] bytes = utf8("a small photo");
        final GroupMessage signedRow = theirRow(AUTHOR, "01", "s.jpg", bytes.length, TRIFA_SYNC_TYPE_NGC_PEERS.value);
        signedRow.file_sha256 = hex(sha256(bytes));
        assertEquals(GroupFileRecordClient.FILL, GroupFileRecordClient.fillOf(signedRow, OTHER, false, bytes));
        // Other bytes, or bytes of another length, than its author signed.
        assertEquals(GroupFileRecordClient.FILL_NONE,
                     GroupFileRecordClient.fillOf(signedRow, AUTHOR, false, utf8("a small phot0")));
        signedRow.filesize = bytes.length + 1L;
        assertEquals(GroupFileRecordClient.FILL_NONE, GroupFileRecordClient.fillOf(signedRow, AUTHOR, false, bytes));

        final GroupMessage nobodys = theirRow(AUTHOR, "02", "n.jpg", bytes.length,
                                              TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value);
        assertEquals(GroupFileRecordClient.FILL, GroupFileRecordClient.fillOf(nobodys, OTHER, false, bytes));
        assertEquals(GroupFileRecordClient.FILL_AND_NAME, GroupFileRecordClient.fillOf(nobodys, AUTHOR, false, bytes));

        final GroupMessage authors = theirRow(AUTHOR, "03", "a.jpg", bytes.length, TRIFA_SYNC_TYPE_NGC_PEERS.value);
        assertEquals(GroupFileRecordClient.FILL, GroupFileRecordClient.fillOf(authors, AUTHOR, false, bytes));
        assertEquals(GroupFileRecordClient.FILL_NONE, GroupFileRecordClient.fillOf(authors, OTHER, false, bytes));

        // A live row without a signature takes its bytes from its author's transfer; a row with its bytes, none.
        final GroupMessage live = theirRow(AUTHOR, "04", "l.jpg", bytes.length, TRIFA_SYNC_TYPE_NONE.value);
        live.was_synced = false;
        assertEquals(GroupFileRecordClient.FILL_NONE, GroupFileRecordClient.fillOf(live, AUTHOR, false, bytes));
        assertEquals(GroupFileRecordClient.FILL_NONE, GroupFileRecordClient.fillOf(nobodys, AUTHOR, true, bytes));
        final GroupMessage ours = theirRow(SELF, "05", "o.jpg", bytes.length, TRIFA_SYNC_TYPE_NONE.value);
        ours.direction = 1;
        assertEquals(GroupFileRecordClient.FILL_NONE, GroupFileRecordClient.fillOf(ours, SELF, false, bytes));
    }

    @Test
    public void a_fill_writes_the_bytes_books_them_and_names_the_row_when_its_author_served_them()
    {
        final byte[] bytes = utf8("a small photo");
        final GroupMessage nobodys = theirRow(AUTHOR, "11", "n.jpg", 30_000L,
                                              TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value);
        assertTrue(GroupFileRecordClient.fill(nobodys, AUTHOR, bytes, false));
        assertEquals(bytes.length, nobodys.filesize);
        assertEquals("n.jpg|" + bytes.length, nobodys.text);
        assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS.value, nobodys.TRIFA_SYNC_TYPE);
        assertEquals(bytes.length, device.written.get(nobodys.id).length);
        assertEquals(Collections.singletonList(bytes.length), device.booked);
        assertEquals(Collections.singletonList(nobodys), device.updated);
        // Its bytes are here now.
        device.bytesHere.add(nobodys.id);
        assertFalse(GroupFileRecordClient.fill(nobodys, AUTHOR, bytes, false));

        // A new member's session books nothing in the budget of a run.
        final GroupMessage session = theirRow(AUTHOR, "12", "s.jpg", 30_000L,
                                              TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value);
        assertTrue(GroupFileRecordClient.fill(session, OTHER, bytes, true));
        assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value, session.TRIFA_SYNC_TYPE);
        assertEquals(1, device.booked.size());

        // Not when the downloads setting does not take it, its transfer runs, or the budget is spent.
        final GroupMessage waits = theirRow(AUTHOR, "13", "w.jpg", 30_000L,
                                            TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value);
        device.takes = false;
        assertFalse(GroupFileRecordClient.fill(waits, AUTHOR, bytes, false));
        device.takes = true;
        device.receiving.add(waits.id);
        assertFalse(GroupFileRecordClient.fill(waits, AUTHOR, bytes, false));
        device.receiving.clear();
        device.fits = false;
        assertFalse(GroupFileRecordClient.fill(waits, AUTHOR, bytes, false));
        device.fits = true;
        device.writeFails = true;
        assertFalse(GroupFileRecordClient.fill(waits, AUTHOR, bytes, false));
        assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value, waits.TRIFA_SYNC_TYPE);
        assertEquals(1, device.booked.size());
    }

    @Test
    public void a_preview_gives_the_row_of_the_record_of_its_server_its_picture()
    {
        final byte[] jpeg = utf8("a preview jpeg");
        final GroupMessage row = theirRow(AUTHOR, "21", "big.jpg", CHUNKED, TRIFA_SYNC_TYPE_NGC_PEERS.value);
        row.tox_group_peer_pubkey_syncer_01 = OTHER;
        // Not of another server, nor while its bytes are here or coming, nor under a setting that does not take it.
        assertFalse(GroupFileRecordClient.previewOver(row, AUTHOR, jpeg));
        device.bytesHere.add(row.id);
        assertFalse(GroupFileRecordClient.previewOver(row, OTHER, jpeg));
        device.bytesHere.clear();
        device.receiving.add(row.id);
        assertFalse(GroupFileRecordClient.previewOver(row, OTHER, jpeg));
        device.receiving.clear();
        device.takes = false;
        assertFalse(GroupFileRecordClient.previewOver(row, OTHER, jpeg));
        device.takes = true;
        assertTrue(device.written.isEmpty());

        assertTrue(GroupFileRecordClient.previewOver(row, OTHER, jpeg));
        assertEquals(jpeg.length, row.filesize);
        assertEquals("big.jpg|" + jpeg.length, row.text);
        assertEquals(jpeg.length, device.written.get(row.id).length);
        // Its author, its signature and its place stay.
        assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS.value, row.TRIFA_SYNC_TYPE);
        assertEquals(AUTHOR, row.tox_group_peer_pubkey);
        assertEquals(Collections.singletonList(row), device.updated);
        // A live row is no row of a record.
        final GroupMessage live = theirRow(AUTHOR, "22", "live.jpg", CHUNKED, TRIFA_SYNC_TYPE_NONE.value);
        live.was_synced = false;
        live.tox_group_peer_pubkey_syncer_01 = OTHER;
        assertFalse(GroupFileRecordClient.previewOver(live, OTHER, jpeg));
    }

    @Test
    public void its_authors_own_begin_names_the_row_nobodys_under_the_name_and_size_it_says()
    {
        final GroupMessage row = theirRow(AUTHOR, "31", "lied.jpg", 1_000L,
                                          TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value);
        // Not from another member, not under no name.
        assertFalse(GroupFileRecordClient.namedByItsBegin(row, OTHER, "clip.mp4", CHUNKED));
        assertFalse(GroupFileRecordClient.namedByItsBegin(row, AUTHOR, "", CHUNKED));
        assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value, row.TRIFA_SYNC_TYPE);

        assertTrue(GroupFileRecordClient.namedByItsBegin(row, AUTHOR.toLowerCase(Locale.ROOT), "clip.mp4", CHUNKED));
        assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS.value, row.TRIFA_SYNC_TYPE);
        assertEquals("clip.mp4", row.file_name_came);
        assertEquals(CHUNKED, row.filesize);
        assertEquals("clip.mp4|" + CHUNKED, row.text);
        // Kept under the name its author gave it, whose kind it is.
        assertEquals("placed-clip.mp4", row.file_name);
        assertEquals(row.path_name + "placed-clip.mp4", row.filename_fullpath);
        assertEquals(Collections.singletonList(row), device.updated);

        // A row of its author, a row with its bytes: nothing to name.
        assertFalse(GroupFileRecordClient.namedByItsBegin(row, AUTHOR, "clip.mp4", CHUNKED));
        final GroupMessage withBytes = theirRow(AUTHOR, "32", "a.jpg", 1_000L,
                                                TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value);
        device.bytesHere.add(withBytes.id);
        assertFalse(GroupFileRecordClient.namedByItsBegin(withBytes, AUTHOR, "a.jpg", 1_000L));
        // The same name: no new place.
        final GroupMessage same = theirRow(AUTHOR, "33", "same.jpg", 1_000L,
                                           TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value);
        assertTrue(GroupFileRecordClient.namedByItsBegin(same, AUTHOR, "same.jpg", 1_000L));
        assertEquals("kept-same.jpg", same.file_name);
    }

    @Test
    public void its_authors_begin_again_names_the_row_its_transfer_fills_in_its_place()
    {
        final GroupMessage asked = theirRow(AUTHOR, "41", "clip.mp4", CHUNKED,
                                            TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value);
        final GroupMessage otherName = theirRow(AUTHOR, "41", "lied.mp4", CHUNKED,
                                                TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value);
        final GroupMessage otherSize = theirRow(AUTHOR, "41", "clip.mp4", CHUNKED + 1L,
                                                TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value);
        GroupFileRecordClient.namedWhileItComes(GROUP, "41", OTHER, "clip.mp4", CHUNKED);
        assertTrue(device.updated.isEmpty());
        GroupFileRecordClient.namedWhileItComes(GROUP, "41", AUTHOR, "clip.mp4", CHUNKED);
        assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS.value, asked.TRIFA_SYNC_TYPE);
        assertEquals("kept-clip.mp4", asked.file_name);
        // A row whose name or size the BEGIN does not say would move while its bytes come: it stays as it is.
        assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value, otherName.TRIFA_SYNC_TYPE);
        assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value, otherSize.TRIFA_SYNC_TYPE);
        assertEquals(Collections.singletonList(asked), device.updated);
    }

    // =============================================================================================
    // The pure rules
    // =============================================================================================

    @Test
    public void the_windows_the_sizes_and_the_notification_of_a_record()
    {
        final long now = 2_000_000_000L;
        assertTrue(GroupFileRecordClient.inWindow(NewMemberHistory.ACCEPT_TODAY, now - 12_000L, now));
        assertFalse(GroupFileRecordClient.inWindow(NewMemberHistory.ACCEPT_TODAY, now - 12_001L, now));
        assertTrue(GroupFileRecordClient.inWindow(NewMemberHistory.ACCEPT_TODAY, now + 300L, now));
        assertFalse(GroupFileRecordClient.inWindow(NewMemberHistory.ACCEPT_TODAY, now + 301L, now));
        assertTrue(GroupFileRecordClient.inWindow(NewMemberHistory.ACCEPT_SESSION, now - 7L * 86_400L, now));
        assertFalse(GroupFileRecordClient.inWindow(NewMemberHistory.ACCEPT_DROP, now, now));

        assertFalse(GroupFileRecordClient.sizeTaken(0L));
        assertTrue(GroupFileRecordClient.sizeTaken(1L));
        assertTrue(GroupFileRecordClient.sizeTaken(200L * 1024L * 1024L));
        assertFalse(GroupFileRecordClient.sizeTaken(200L * 1024L * 1024L + 1L));
        assertFalse(GroupFileRecordClient.sizeTaken(-1L));

        final long fresh = NOW_MS - 1_000L;
        assertTrue(GroupFileRecordClient.tells(false, true, false, fresh, NOW_MS));
        assertTrue(GroupFileRecordClient.tells(false, false, true, fresh, NOW_MS));
        assertFalse(GroupFileRecordClient.tells(false, false, false, fresh, NOW_MS));
        assertFalse(GroupFileRecordClient.tells(true, true, true, fresh, NOW_MS));
        assertFalse(GroupFileRecordClient.tells(false, true, true, NOW_MS - 3_600_000L, NOW_MS));
    }

    /**
     * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rules 5 and 11): the row a proving record makes
     * or names keeps the tail it brought with the row (GroupFileTailBook), drawn as long as the row lives, and with it
     * from the first time it is drawn; a record that withholds its tail or proves nothing gives its row none.
     */
    @Test
    public void the_row_a_proving_record_makes_or_names_keeps_its_tail_with_it_and_a_withheld_one_none()
    {
        final Connection saved = OrmaDatabase.sqldb;
        final SQLiteDatabase db = SQLiteDatabase.create(null);
        try
        {
            OrmaDatabase.sqldb = SqliteJdbcForTest.connection(db, () -> {
            });
            db.execSQL(GroupFileTailBook.SCHEMA_SQL);
            final Made photo = signed(AUTHOR, authorPair, "photo.jpg", CHUNKED, PHOTO_TAIL, TS);
            assertEquals(GroupFileRecordClient.STORED, take(OTHER, photo.record));
            assertArrayEquals(PHOTO_TAIL, GroupFileTailBook.tailOf(device.rows.get(0).id));
            assertNotNull(device.drawnAtStore.get(0));
            assertEquals(1200, device.drawnAtStore.get(0).width);

            final Made video = withheld(signed(AUTHOR, authorPair, "clip.mp4", 5_000_000L, VIDEO_TAIL, TS));
            assertEquals(GroupFileRecordClient.STORED, take(OTHER, video.record));
            assertNull(GroupFileTailBook.tailOf(device.rows.get(1).id));
            assertNull(device.drawnAtStore.get(1));

            // Nobody's: an unsigned record made it. Its signed record names it, with its tail.
            final Made named = signed(AUTHOR, authorPair, "named.jpg", CHUNKED, PHOTO_TAIL, TS);
            assertEquals(GroupFileRecordClient.STORED,
                         take(OTHER, unsigned(AUTHOR, "named.jpg", CHUNKED, TS, named.fileId).record));
            final GroupMessage row = device.rows.get(2);
            assertNull(GroupFileTailBook.tailOf(row.id));
            assertEquals(GroupFileRecordClient.NAMED, take(OTHER, named.record));
            assertArrayEquals(PHOTO_TAIL, GroupFileTailBook.tailOf(row.id));
            assertEquals(1, device.drawnAtUpdate.size());
            assertNotNull(device.drawnAtUpdate.get(0));
            assertEquals(1200, device.drawnAtUpdate.get(0).width);
        }
        finally
        {
            OrmaDatabase.sqldb = saved;
            db.close();
        }
    }

    /**
     * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 5): a record that proves nothing gives its row
     * the hash of the tail it says, withheld or not. That hash is the record's word, not a proof: the row keeps no
     * signature. The row is drawn only with a tail of that hash: one its record withheld, once a BEGIN of the file
     * brings a tail with that hash, whoever sends it; a BEGIN with another tail changes nothing.
     */
    @Test
    public void a_record_that_proves_nothing_gives_its_row_the_hash_of_its_tail_and_only_that_tail_is_drawn()
    {
        withTailBook(() -> {
            // Unsigned, withheld, relayed by another member: as a new member's session sends it.
            final Made relayed = unsignedOf(AUTHOR, "clip.mp4", CHUNKED, TS, VIDEO_TAIL, GroupFileRecord.FLAG_WITHHELD);
            assertEquals(GroupFileRecordClient.STORED, take(OTHER, relayed.record));
            final GroupMessage row = device.rows.get(0);
            assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value, row.TRIFA_SYNC_TYPE);
            assertEquals(hex(sha256(VIDEO_TAIL)), row.file_tail_sha256);
            assertNull(row.file_sig);
            assertNull(row.file_sha256);
            assertEquals(0L, row.file_sig_ts);
            assertNull(device.drawnAtStore.get(0));

            // A BEGIN of its file with another tail, from a member that is not its author: drawn with none still.
            final byte[] another = BeginTail.write(LargeFileRules.TheirFileKind.VIDEO, 640, 360, 15_000L, null);
            assertNotNull(another);
            begins(OTHER, relayed.fileId, "clip.mp4", CHUNKED, another);
            assertNull(BeginTail.drawn(row.msg_id_hash, row.file_tail_sha256));
            assertNull(GroupFileTailBook.tailOf(row.id));
            assertTrue(redrawn.isEmpty());

            // A BEGIN with the tail of that hash: kept with the row, which is drawn again with it at once.
            begins(OTHER, relayed.fileId, "clip.mp4", CHUNKED, VIDEO_TAIL);
            assertArrayEquals(VIDEO_TAIL, GroupFileTailBook.tailOf(row.id));
            assertEquals(Collections.singletonList(row), redrawn);
            final BeginTail.Tail drawn = BeginTail.drawn(row.msg_id_hash, row.file_tail_sha256);
            assertNotNull(drawn);
            assertEquals(1920, drawn.width);
            // Another tail after it changes nothing.
            begins(OTHER, relayed.fileId, "clip.mp4", CHUNKED, another);
            assertEquals(1920, BeginTail.drawn(row.msg_id_hash, row.file_tail_sha256).width);
            assertArrayEquals(VIDEO_TAIL, GroupFileTailBook.tailOf(row.id));
            // Nobody's still, and nothing proves it: no signature, no tail for the records this device serves.
            assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value, row.TRIFA_SYNC_TYPE);
            assertNull(row.file_sig);
            assertNull(GroupFileTails.get(GROUP, relayed.fileIdHex));
        });
    }

    /**
     * KHANDAQ (GRP-28, rule 5): the tail that a record which proves nothing brought stays with its row, under the hash
     * the record said, so the row is drawn with it after the app starts again too. It is not kept for the records this
     * device serves (GroupFileTails): no record goes of a row of the history (F-6).
     */
    @Test
    public void the_tail_a_record_that_proves_nothing_brought_stays_with_its_row_after_a_restart()
    {
        withTailBook(() -> {
            // Signed by a member whose key this device has not learned, and signed by nobody: neither proves anything.
            known.remove(AUTHOR);
            final Made unknownKey = signed(AUTHOR, authorPair, "c.jpg", CHUNKED, PHOTO_TAIL, TS);
            final Made unsigned = unsignedOf(AUTHOR, "lesson.mp4", CHUNKED, TS, VIDEO_TAIL, 0);
            assertEquals(GroupFileRecordClient.STORED, take(OTHER, unknownKey.record));
            assertEquals(GroupFileRecordClient.STORED, take(OTHER, unsigned.record));
            final GroupMessage photo = device.rows.get(0);
            final GroupMessage video = device.rows.get(1);
            assertNull(photo.file_sig);
            assertNull(video.file_sig);
            assertEquals(hex(sha256(PHOTO_TAIL)), photo.file_tail_sha256);
            assertEquals(hex(sha256(VIDEO_TAIL)), video.file_tail_sha256);
            assertArrayEquals(PHOTO_TAIL, GroupFileTailBook.tailOf(photo.id));
            assertArrayEquals(VIDEO_TAIL, GroupFileTailBook.tailOf(video.id));
            assertNull(GroupFileTails.get(GROUP, unknownKey.fileIdHex));
            assertNull(GroupFileTails.get(GROUP, unsigned.fileIdHex));
            // Drawn with it from the first time; a BEGIN of the file with another tail changes nothing.
            assertEquals(1200, device.drawnAtStore.get(0).width);
            assertEquals(1920, device.drawnAtStore.get(1).width);
            final byte[] another = BeginTail.write(LargeFileRules.TheirFileKind.VIDEO, 640, 360, 15_000L, null);
            assertNotNull(another);
            begins(OTHER, unsigned.fileId, "lesson.mp4", CHUNKED, another);
            assertEquals(1920, BeginTail.drawn(video.msg_id_hash, video.file_tail_sha256).width);

            // The app starts again: the rows are read back, and the tails of the run are gone.
            BeginTail.forgetAll();
            final GroupMessage photoAgain = readBack(photo);
            final GroupMessage videoAgain = readBack(video);
            assertNull(BeginTail.drawn(photoAgain.msg_id_hash, photoAgain.file_tail_sha256));
            GroupFileTailBook.forRun(Arrays.asList(photoAgain, videoAgain));
            final BeginTail.Tail photoDrawn = BeginTail.drawn(photoAgain.msg_id_hash, photoAgain.file_tail_sha256);
            final BeginTail.Tail videoDrawn = BeginTail.drawn(videoAgain.msg_id_hash, videoAgain.file_tail_sha256);
            assertNotNull(photoDrawn);
            assertNotNull(videoDrawn);
            assertEquals(1200, photoDrawn.width);
            assertEquals(1920, videoDrawn.width);
        });
    }

    /**
     * KHANDAQ (GRP-28, rule 5): its author's own BEGIN names a row nobody's with the tail it says, as with the name and
     * the size it says: the row keeps the hash of that tail, no longer the one the record of another member said,
     * keeps the tail and is drawn with it, after a restart too, and a BEGIN with the record's tail changes it no more.
     * The row keeps no signature still. A BEGIN of its author that this device did not keep (its tail did not hold,
     * rule 3) leaves the hash the record said.
     */
    @Test
    public void its_authors_own_begin_gives_the_row_nobodys_the_tail_it_says_over_the_one_its_record_said()
    {
        withTailBook(() -> {
            final Made relayed = unsignedOf(AUTHOR, "clip.mp4", CHUNKED, TS, VIDEO_TAIL, 0);
            assertEquals(GroupFileRecordClient.STORED, take(OTHER, relayed.record));
            final GroupMessage row = device.rows.get(0);
            final byte[] own = BeginTail.write(LargeFileRules.TheirFileKind.VIDEO, 640, 360, 15_000L, null);
            assertNotNull(own);
            // Its author's BEGIN, as NgcGroupFileTransfer.handleBegin takes it: kept for its 02 52, then the naming.
            begins(AUTHOR, relayed.fileId, "clip.mp4", CHUNKED, own);
            assertTrue(GroupFileRecordClient.namedByItsBegin(row, AUTHOR, "clip.mp4", CHUNKED));
            assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS.value, row.TRIFA_SYNC_TYPE);
            assertEquals(hex(sha256(own)), row.file_tail_sha256);
            assertArrayEquals(own, GroupFileTailBook.tailOf(row.id));
            assertNull(row.file_sig);
            // Drawn with it as it is named.
            assertEquals(Collections.singletonList(row), device.updated);
            assertEquals(640, device.drawnAtUpdate.get(0).width);
            // The tail the record said, from any member, changes it no more.
            begins(OTHER, relayed.fileId, "clip.mp4", CHUNKED, VIDEO_TAIL);
            assertEquals(640, BeginTail.drawn(row.msg_id_hash, row.file_tail_sha256).width);
            assertArrayEquals(own, GroupFileTailBook.tailOf(row.id));
            // After a restart.
            BeginTail.forgetAll();
            final GroupMessage again = readBack(row);
            GroupFileTailBook.forRun(Collections.singletonList(again));
            final BeginTail.Tail drawn = BeginTail.drawn(again.msg_id_hash, again.file_tail_sha256);
            assertNotNull(drawn);
            assertEquals(640, drawn.width);

            // A BEGIN of its author that says no tail: the row says none, and is drawn with none.
            final Made second = unsignedOf(AUTHOR, "talk.mp4", CHUNKED, TS, VIDEO_TAIL, 0);
            assertEquals(GroupFileRecordClient.STORED, take(OTHER, second.record));
            final GroupMessage plain = device.rows.get(1);
            begins(AUTHOR, second.fileId, "talk.mp4", CHUNKED, new byte[0]);
            assertTrue(GroupFileRecordClient.namedByItsBegin(plain, AUTHOR, "talk.mp4", CHUNKED));
            assertEquals(hex(sha256(new byte[0])), plain.file_tail_sha256);
            assertNull(GroupFileTailBook.tailOf(plain.id));
            assertNull(BeginTail.drawn(plain.msg_id_hash, plain.file_tail_sha256));

            // Named by its author with no BEGIN of its author kept here: the hash the record said stays.
            final Made third = unsignedOf(AUTHOR, "film.mp4", CHUNKED, TS, VIDEO_TAIL, 0);
            assertEquals(GroupFileRecordClient.STORED, take(OTHER, third.record));
            final GroupMessage kept = device.rows.get(2);
            begins(OTHER, third.fileId, "film.mp4", CHUNKED, own);
            assertTrue(GroupFileRecordClient.namedByItsBegin(kept, AUTHOR, "film.mp4", CHUNKED));
            assertEquals(hex(sha256(VIDEO_TAIL)), kept.file_tail_sha256);
            assertArrayEquals(VIDEO_TAIL, GroupFileTailBook.tailOf(kept.id));
        });
    }

    /**
     * KHANDAQ (GRP-28, rules 4, 6 and 7): the hash that a row whose record proves nothing keeps of its tail, and that
     * tail, serve its drawing alone. Such a row is no source of its file, no holder serves it, and no record goes of
     * it, also when its record said that its sender holds the file, and after the app starts again too. Had a signed
     * record proved it, it would be a source and served: its proof alone keeps it from them.
     */
    @Test
    public void a_row_whose_record_proves_nothing_is_no_source_nor_served_nor_recorded_whatever_tail_it_keeps()
    {
        withTailBook(() -> {
            final Made relayed = unsignedOf(AUTHOR, "c.jpg", CHUNKED, TS, PHOTO_TAIL, GroupFileRecord.FLAG_HOLDS);
            assertTrue(relayed.record.holds());
            assertEquals(GroupFileRecordClient.STORED, take(OTHER, relayed.record));
            final GroupMessage row = device.rows.get(0);
            assertEquals(hex(sha256(PHOTO_TAIL)), row.file_tail_sha256);
            assertArrayEquals(PHOTO_TAIL, GroupFileTailBook.tailOf(row.id));
            assertTrue(device.sourced.isEmpty());

            final HoldsAll holder = new HoldsAll();
            final List<byte[]> records = new ArrayList<>();
            GroupFileRecordServer.useForTest(new GroupFileRecordServer.Device()
            {
                @Override
                public boolean serves(final GroupMessage gm)
                {
                    // The rule of the history that the app's serve applies (GroupFileRecordServer.APP).
                    return NgcHistoryServePolicy.isServable(gm);
                }

                @Override
                public byte[] authorName(final GroupMessage gm)
                {
                    return AUTHOR_NAME;
                }

                @Override
                public boolean holds(final GroupMessage gm)
                {
                    return true;
                }
            });
            final byte[] ask = GroupFileHolderRequest.packet(relayed.fileId, new int[0]);
            assertNotNull(ask);
            for (int run = 0; run < 2; run++)
            {
                final GroupMessage seen;
                if (run == 0)
                {
                    seen = row;
                }
                else
                {
                    // The app starts again: the row read back, nothing of the run kept, drawn with its tail.
                    BeginTail.forgetAll();
                    GroupFileSources.clearForTest();
                    seen = readBack(row);
                    GroupFileTailBook.forRun(Collections.singletonList(seen));
                    assertEquals(1200, BeginTail.drawn(seen.msg_id_hash, seen.file_tail_sha256).width);
                }
                GroupFileHolderServe.useForTest(holder);
                holder.row = seen;
                // No source: neither its sender, whose record said that it holds the file, nor anyone.
                assertFalse(GroupFileRecordServer.keepsSignature(seen));
                assertFalse(GroupFileSources.sourced(seen));
                assertFalse(GroupFileSources.hasSource(seen, OTHER::equalsIgnoreCase, NOW_MS));
                // No holder serves it.
                assertFalse(GroupFileHolderServe.holds(seen, NOW_MS));
                GroupFileHolderServe.onPacket(GROUP_NUMBER, 11L, ask, ask.length);
                assertTrue(holder.done.toString(), holder.done.isEmpty());
                // No record of it: a row of the history is no row this device got first hand (F-6).
                assertFalse(NgcHistoryServePolicy.isServable(seen));
                final GroupFileRecordServer.Plan plan =
                        GroupFileRecordServer.ofRecent(GROUP, HoldsAll.ASKER, Collections.singletonList(seen),
                                                       records::add);
                assertFalse(plan.send(seen));
                assertTrue(records.isEmpty());
            }

            // The same row, had a signed record proved it (its signed time, hash and signature): a source, and served.
            final GroupMessage proved = readBack(row);
            proved.file_sig_ts = NOW_MS / 1000L - 3600L;
            proved.file_sha256 = hex(sha256(utf8("the bytes of c.jpg")));
            proved.file_sig = "6B".repeat(64);
            holder.row = proved;
            assertTrue(GroupFileSources.sourced(proved));
            assertTrue(GroupFileHolderServe.holds(proved, NOW_MS));
        });
    }

    /**
     * KHANDAQ (GRP-28, rule 5): a row nobody's that keeps its author's signature (as a live 02 52 of its author keeps
     * it) keeps the tail the signature covers when its author's BEGIN names it: that BEGIN gives it no other hash.
     */
    @Test
    public void a_row_nobodys_that_keeps_its_authors_signature_keeps_its_signed_tail_when_its_authors_begin_names_it()
    {
        withTailBook(() -> {
            final Made relayed = unsignedOf(AUTHOR, "clip.mp4", CHUNKED, TS, VIDEO_TAIL, 0);
            assertEquals(GroupFileRecordClient.STORED, take(OTHER, relayed.record));
            final GroupMessage row = device.rows.get(0);
            row.file_sig_ts = TS;
            row.file_sha256 = hex(sha256(utf8("the bytes of clip.mp4")));
            row.file_sig = "6B".repeat(64);
            assertTrue(GroupFileRecordServer.keepsSignature(row));
            final byte[] own = BeginTail.write(LargeFileRules.TheirFileKind.VIDEO, 640, 360, 15_000L, null);
            begins(AUTHOR, relayed.fileId, "clip.mp4", CHUNKED, own);
            assertTrue(GroupFileRecordClient.namedByItsBegin(row, AUTHOR, "clip.mp4", CHUNKED));
            assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS.value, row.TRIFA_SYNC_TYPE);
            assertEquals(hex(sha256(VIDEO_TAIL)), row.file_tail_sha256);
            assertArrayEquals(VIDEO_TAIL, GroupFileTailBook.tailOf(row.id));
        });
    }

    @Test
    public void the_tail_of_a_record_is_read_as_the_tail_of_a_begin_with_its_id_and_name()
    {
        final byte[] id = new byte[32];
        id[31] = 7;
        final BeginTail.Tail photo = BeginTail.ofRecord(id, utf8("photo.jpg"), PHOTO_TAIL);
        assertNotNull(photo);
        assertSame(LargeFileRules.TheirFileKind.PHOTO, photo.kind);
        assertEquals(1200, photo.width);
        // A tail of a photo under the name of another kind, a tail that does not hold, says nothing.
        assertNull(BeginTail.ofRecord(id, utf8("notes.pdf"), PHOTO_TAIL));
        assertNull(BeginTail.ofRecord(id, utf8("clip.mp4"), PHOTO_TAIL));
        assertNull(BeginTail.ofRecord(id, utf8("photo.jpg"), new byte[0]));
        assertNull(BeginTail.ofRecord(id, utf8("photo.jpg"), utf8("not a tail")));
        assertNull(BeginTail.ofRecord(new byte[31], utf8("photo.jpg"), PHOTO_TAIL));
        assertNull(BeginTail.ofRecord(id, new byte[256], PHOTO_TAIL));
        assertNotNull(BeginTail.ofRecord(id, utf8("clip.mp4"), VIDEO_TAIL));
        // A circle's id says its length and side: a tail that says others is not kept.
        final byte[] circle = ByteBuffer.allocate(32).put(new byte[]{0x4B, 0x51, 0x56, 0x01}).putInt(15_000)
                .putShort((short) 480).array();
        final byte[] square = BeginTail.write(LargeFileRules.TheirFileKind.VIDEO, 480, 480, 15_000L, null);
        assertNotNull(BeginTail.ofRecord(circle, utf8("c.mp4"), square));
        final byte[] wide = BeginTail.write(LargeFileRules.TheirFileKind.VIDEO, 640, 480, 15_000L, null);
        assertNull(BeginTail.ofRecord(circle, utf8("c.mp4"), wide));
    }

    // =============================================================================================
    // Wiring
    // =============================================================================================

    @Test
    public void the_records_come_to_us_alone_and_what_follows_them_reaches_their_rows()
    {
        final String main = read(JAVA + "MainActivity.java");
        assertInOrder(bare(body(main, "static void android_tox_callback_group_custom_private_packet_cb_method(")),
                      "if(GroupFileSignature.isFileSignature(data,length))",
                      "if(GroupFileRecord.isFileRecord(data,length)){GroupFileRecordClient.onPacket(group_number,"
                      + "peer_id,data,length);return;}",
                      "if(routeNgcChunkedFileTransferPacket(group_number,peer_id,data,length))");
        final String helper = read(JAVA + "HelperGroup.java");
        assertInOrder(bare(body(helper, "static void handle_incoming_sync_group_file(")),
                      "NewMemberHistoryClient.accept(", "NgcHistoryPrivacy.takesRecent(",
                      "if(gm!=null){if(GroupFileRecordClient.fill(gm,syncer_pubkey,file_byte_buf,new_member_row)"
                      + "&&new_member_row){NewMemberHistoryClient.rowStored(", "return;}",
                      "group_file_add_from_sync(");
        assertInOrder(bare(body(helper, "static boolean store_new_member_file(")),
                      "if(held!=null&&!held.isEmpty()){if(!preview||!GroupFileRecordClient.previewOver(held.get(0),"
                      + "server_pubkey,bytes)){returnfalse;}mark_new_member_preview(group_identifier,"
                      + "message_id_hash);returntrue;}",
                      "group_file_add_from_sync(");
        final String transfer = read(JAVA + "NgcGroupFileTransfer.java");
        assertInOrder(bare(body(transfer, "static void handleIncomingBegin(")),
                      "NACKS.heard(receiveDoneKey(groupId,msgIdHex));GroupFileRecordClient.namedWhileItComes(groupId,"
                      + "msgIdHex,beginFromPubkey,displayFilename,totalSize);"
                      + "flushOrphanChunks(groupNumber,assemblyKey);return;",
                      "if(isGroupMessageMediaReady(dbMessage,null)){GroupFileRecordClient.captionOfItsBegin(groupId,"
                      + "msgIdHex,beginFromPubkey,caption);return;}",
                      "handleBegin:dropforeign-origin",
                      "GroupFileRecordClient.namedByItsBegin(dbMessage,beginFromPubkey,displayFilename,totalSize);",
                      "if(!HelperGroup.ngc_incoming_download_allowed(", "createAssembly(");
        // The budget of a run is the one the 01 03s and the texts of the history book.
        assertTrue(bare(body(helper, "private static boolean group_file_add_from_sync("))
                           .contains("seeded_history_sync_budget(group_identifier)"));
        assertTrue(bare(body(helper, "static boolean group_message_add_from_sync("))
                           .contains("seeded_history_sync_budget(group_identifier)"));
    }

    // =============================================================================================
    // Rows of the history that ask for their bytes by themselves (GRP-28, rule 5)
    // =============================================================================================

    @Test
    public void rows_of_the_history_in_chunks_ask_for_their_bytes_by_themselves_four_at_a_time()
    {
        final List<GroupMessage> coming = historyRows(GROUP, 4);
        for (final GroupMessage row : coming)
        {
            assertTrue(asks(row));
        }
        // The fifth asks nothing and waits for a tap from now on.
        final GroupMessage fifth = historyRow(GROUP, CHUNKED);
        assertFalse(asks(fifth));
        assertEquals(Collections.singletonList(fifth), device.waited);
        // A row that comes goes on asking, as often as it asks.
        for (final GroupMessage row : coming)
        {
            assertTrue(asks(row));
        }
        assertEquals(1, device.waited.size());
        // The count is the chat's: a row of the history of another group asks.
        assertTrue(asks(historyRow(GROUP_2, CHUNKED)));
        // A live file, and a file of one packet of the history, are not counted: they ask, and the next row of the
        // history of the chat still waits.
        final GroupMessage live = historyRow(GROUP, CHUNKED);
        live.was_synced = false;
        assertTrue(asks(live));
        assertTrue(asks(historyRow(GROUP, ONE_PACKET)));
        final GroupMessage sixth = historyRow(GROUP, CHUNKED);
        assertFalse(asks(sixth));
        assertEquals(Arrays.asList(fifth, sixth), device.waited);
    }

    @Test
    public void a_place_frees_when_a_row_that_comes_is_whole_stops_is_given_up_or_goes()
    {
        final List<GroupMessage> coming = historyRows(GROUP, 4);
        for (final GroupMessage row : coming)
        {
            assertTrue(asks(row));
        }
        assertFalse(asks(historyRow(GROUP, CHUNKED)));
        // Its bytes are whole.
        device.bytesHere.add(coming.get(0).id);
        assertTrue(asks(historyRow(GROUP, CHUNKED)));
        // It stopped: declined, cancelled, or kept out by the group's moderation.
        device.stopped.add(coming.get(1).id);
        assertTrue(asks(historyRow(GROUP, CHUNKED)));
        // It was given up after a minute of silence.
        device.givenUp.add(coming.get(2).id);
        assertTrue(asks(historyRow(GROUP, CHUNKED)));
        // Its row went.
        device.rows.remove(coming.get(3));
        assertTrue(asks(historyRow(GROUP, CHUNKED)));
        // Four come again: the next one waits.
        assertFalse(asks(historyRow(GROUP, CHUNKED)));
        assertEquals(2, device.waited.size());
    }

    @Test
    public void a_tap_is_never_refused_and_its_row_counts_as_one_that_comes()
    {
        final List<GroupMessage> coming = historyRows(GROUP, 4);
        for (final GroupMessage row : coming)
        {
            assertTrue(asks(row));
        }
        final GroupMessage tapped = historyRow(GROUP, CHUNKED);
        device.tapped.add(tapped.id);
        assertTrue(asks(tapped));
        assertTrue(device.waited.isEmpty());
        // Two of the four are whole: the tapped row and a tapped file of one packet of the history make four again.
        device.bytesHere.add(coming.get(0).id);
        device.bytesHere.add(coming.get(1).id);
        final GroupMessage onePacket = historyRow(GROUP, ONE_PACKET);
        device.tapped.add(onePacket.id);
        assertTrue(asks(onePacket));
        final GroupMessage next = historyRow(GROUP, CHUNKED);
        assertFalse(asks(next));
        assertEquals(Collections.singletonList(next), device.waited);
    }

    @Test
    public void a_row_whose_bytes_come_already_goes_on_and_counts()
    {
        for (final GroupMessage row : historyRows(GROUP, 3))
        {
            assertTrue(asks(row));
        }
        // Its BEGIN was taken before it asked: it comes, the fourth.
        final GroupMessage begun = historyRow(GROUP, CHUNKED);
        device.receiving.add(begun.id);
        assertTrue(asks(begun));
        assertFalse(asks(historyRow(GROUP, CHUNKED)));
        // Past the four, one more whose bytes come is not stopped either.
        final GroupMessage alsoBegun = historyRow(GROUP, CHUNKED);
        device.receiving.add(alsoBegun.id);
        assertTrue(asks(alsoBegun));
        assertEquals(1, device.waited.size());
    }

    @Test
    public void a_record_of_a_new_members_session_in_chunks_waits_for_a_tap_from_the_start()
    {
        device.session = NewMemberHistory.ACCEPT_SESSION;
        assertEquals(GroupFileRecordClient.STORED,
                     take(OTHER, signed(AUTHOR, authorPair, "talk.mp4", CHUNKED, VIDEO_TAIL, TS - 600L).record));
        final GroupMessage talk = device.rows.get(0);
        assertEquals(Collections.singletonList(talk), device.waited);
        assertTrue(device.fetched.isEmpty());
        // One of one packet comes whole in the 01 03 after it, by the downloads setting: nothing marks it.
        assertEquals(GroupFileRecordClient.STORED,
                     take(OTHER, unsigned(AUTHOR, "note.pdf", ONE_PACKET, TS - 300L).record));
        assertEquals(1, device.waited.size());
        // Out of a session a record in chunks is asked for as before; it is counted where it asks.
        device.session = NewMemberHistory.ACCEPT_TODAY;
        assertEquals(GroupFileRecordClient.STORED, take(OTHER, unsigned(AUTHOR, "x.pdf", CHUNKED, TS).record));
        assertEquals(Collections.singletonList(device.rows.get(2)), device.fetched);
        assertEquals(1, device.waited.size());
    }

    @Test
    public void a_row_whose_author_is_away_when_its_record_comes_waits_for_a_tap_from_then_on()
    {
        // A row that does not keep its author's signature, its author not in the group as its record comes, and a row
        // of Khandaq Community wait for a tap from then on, as on iOS, and are not asked for.
        final Made away = unsigned(AUTHOR, "away.pdf", CHUNKED, TS);
        device.waitingFromRecord.add(away.fileIdHex.toLowerCase(Locale.ROOT));
        assertEquals(GroupFileRecordClient.STORED, take(OTHER, away.record));
        assertTrue(device.fetched.isEmpty());
        assertEquals(Collections.singletonList(device.rows.get(0)), device.waited);
        // Any other row is asked for, as before: one that the downloads setting or a member hidden here keep back now,
        // or that waits for a source, comes by itself later, under the count.
        assertEquals(GroupFileRecordClient.STORED, take(OTHER, unsigned(AUTHOR, "here.pdf", CHUNKED, TS).record));
        assertEquals(Collections.singletonList(device.rows.get(1)), device.fetched);
        assertEquals(1, device.waited.size());
    }

    @Test
    public void the_app_judges_which_rows_wait_from_their_record()
    {
        // A row of Khandaq Community, and one that does not keep its author's signature whose author is away. Not one
        // the downloads setting or a member hidden here keep back, nor one that keeps its author's signature.
        assertTrue(bare(body(read(JAVA + "GroupFileRecordClient.java"),
                             "public boolean waitsFromItsRecord(final GroupMessage row)")).contains(
                "returnKhandaqCommunity.isCommunity(row.group_identifier)"
                + "||(!GroupFileSources.sourced(row)&&!HelperGroup.is_group_message_sender_online(row));"));
    }

    @Test
    public void every_path_that_asks_for_the_bytes_of_a_row_asks_through_the_count()
    {
        // Each ask by itself (a record taken, its author or a source online, the row drawn) and each tap.
        final String helper = read(JAVA + "HelperGroup.java");
        assertInOrder(bare(body(helper, "static void retry_group_incoming_file_download(")),
                      "if(!ngc_incoming_download_allowed(message)){return;}",
                      "if(!GroupFileRecordClient.asks(message)){return;}",
                      "NgcGroupFileTransfer.prepareRetryReceive(message);");
        assertInOrder(bare(body(helper, "static void kickstart_incoming_chunked_file_transfer(")),
                      "if(!ngc_incoming_download_allowed(message)){return;}",
                      "if(!GroupFileRecordClient.asks(message)){return;}",
                      "record_ngc_transfer_started(message.group_identifier,message.msg_id_hash);");
    }

    @Test
    public void a_begin_takes_no_row_of_the_history_that_did_not_ask_here_even_under_the_count()
    {
        // Three rows ask; a fourth never asked here.
        for (final GroupMessage row : historyRows(GROUP, 3))
        {
            assertTrue(asks(row));
        }
        final GroupMessage fourth = historyRow(GROUP, CHUNKED);
        // A BEGIN of it takes it not, under the count as it is, and the row stays as it is: it does not wait for a tap.
        assertFalse(beginTakes(fourth));
        assertTrue(device.waited.isEmpty());
        // Nor does it take a place in the count: another row takes the fourth, and then its BEGIN.
        final GroupMessage other = historyRow(GROUP, CHUNKED);
        assertTrue(asks(other));
        assertTrue(beginTakes(other));
    }

    @Test
    public void a_begin_takes_a_row_that_comes_or_was_tapped_past_the_count()
    {
        // Four rows ask: the count is full. A BEGIN of one of them takes it.
        final List<GroupMessage> four = historyRows(GROUP, 4);
        for (final GroupMessage row : four)
        {
            assertTrue(asks(row));
        }
        assertTrue(beginTakes(four.get(0)));
        // So does one of a row tapped, and one of a row whose bytes come already, past the count as it is.
        final GroupMessage tapped = historyRow(GROUP, CHUNKED);
        device.tapped.add(tapped.id);
        assertTrue(beginTakes(tapped));
        final GroupMessage receiving = historyRow(GROUP, CHUNKED);
        device.receiving.add(receiving.id);
        assertTrue(beginTakes(receiving));
        // A live file, a file of one packet of the history and a file with no row yet are taken as before.
        final GroupMessage live = historyRow(GROUP, CHUNKED);
        live.was_synced = false;
        assertTrue(beginTakes(live));
        assertTrue(beginTakes(historyRow(GROUP, ONE_PACKET)));
        assertTrue(beginTakes(null));
        assertTrue(device.waited.isEmpty());
    }

    @Test
    public void a_begin_takes_a_row_given_up_here_whatever_the_count_and_it_counts_again()
    {
        // Four rows ask: the count is full.
        final List<GroupMessage> four = historyRows(GROUP, 4);
        for (final GroupMessage row : four)
        {
            assertTrue(asks(row));
        }
        // One is given up after a minute with no chunk: its place goes to another row.
        device.givenUp.add(four.get(1).id);
        assertTrue(asks(historyRow(GROUP, CHUNKED)));
        // A BEGIN of the row given up takes it, past the count as it is: it asked here.
        assertTrue(beginTakes(four.get(1)));
        // Its bytes come again, and it counts: one row whole frees no place for another.
        device.givenUp.remove(four.get(1).id);
        device.bytesHere.add(four.get(0).id);
        assertFalse(asks(historyRow(GROUP, CHUNKED)));
    }

    @Test
    public void a_begin_takes_a_row_that_asked_before_a_restart_whatever_the_count()
    {
        // A row asks, and the app starts again: the count of the run is gone, what asked here is kept.
        final GroupMessage before = historyRow(GROUP, CHUNKED);
        assertTrue(asks(before));
        restart();
        // Four other rows ask in the new run: the count is full.
        for (final GroupMessage row : historyRows(GROUP, 4))
        {
            assertTrue(asks(row));
        }
        // A BEGIN of the row that asked before takes it, past the count as it is.
        assertTrue(beginTakes(before));
        assertTrue(device.waited.isEmpty());
    }

    @Test
    public void a_row_that_asked_here_does_not_wait_for_a_tap_when_its_own_ask_is_refused_past_the_count()
    {
        // A row asks, and the app starts again; four other rows ask in the new run: the count is full.
        final GroupMessage before = historyRow(GROUP, CHUNKED);
        assertTrue(asks(before));
        restart();
        final List<GroupMessage> four = historyRows(GROUP, 4);
        for (final GroupMessage row : four)
        {
            assertTrue(asks(row));
        }
        // It asks by itself again, as its author comes online, and the count refuses it: it stays as it is, as on
        // iOS, and does not wait for a tap.
        assertFalse(asks(before));
        assertTrue(device.waited.isEmpty());
        // Nor does a row given up here, whose place went to another row.
        final GroupMessage givenUp = four.get(1);
        device.givenUp.add(givenUp.id);
        assertTrue(asks(historyRow(GROUP, CHUNKED)));
        assertFalse(asks(givenUp));
        assertTrue(device.waited.isEmpty());
        // A BEGIN takes each, past the count as it is.
        assertTrue(beginTakes(before));
        assertTrue(beginTakes(givenUp));
        // A row that never asked here waits for a tap when the count refuses it, as before.
        final GroupMessage never = historyRow(GROUP, CHUNKED);
        assertFalse(asks(never));
        assertEquals(Collections.singletonList(never), device.waited);
    }

    @Test
    public void the_app_keeps_the_rows_that_asked_here_in_g_opts()
    {
        final String client = read(JAVA + "GroupFileRecordClient.java");
        assertTrue(bare(body(client, "public boolean askedHere(final GroupMessage row)")).contains(
                "returnHelperGroup.is_ngc_asked_here(row.group_identifier,row.msg_id_hash);"));
        assertTrue(bare(body(client, "public void asked(final GroupMessage row)")).contains(
                "HelperGroup.mark_ngc_asked_here(row.group_identifier,row.msg_id_hash);"));
        assertTrue(bare(body(read(JAVA + "NgcGroupFileTransfer.java"), "static boolean beginTakes(")).contains(
                "returnGroupFileRecordClient.beginTakes(dbMessage);"));
    }

    @Test
    public void a_begin_is_judged_after_the_downloads_setting_and_before_its_assembly()
    {
        // After the downloads setting, so that a file it does not take counts for nothing; before the assembly that a
        // BEGIN taken over a stalled one replaces, so that a BEGIN refused costs nothing.
        final String transfer = read(JAVA + "NgcGroupFileTransfer.java");
        assertInOrder(bare(body(transfer, "static void handleIncomingBegin(")),
                      "if(!HelperGroup.ngc_incoming_download_allowed(groupId,msgIdHex,displayFilename,totalSize,"
                      + "beginFromPubkey)||((v2!=null)&&!wantedV2(groupId,msgIdHex)))",
                      "if(!beginTakes(dbMessage)){return;}",
                      "if(replaceExisting)",
                      "createAssembly(");
    }

    // =============================================================================================
    // Helpers
    // =============================================================================================

    /** A row of the history of a file (was_synced), as a record makes it, here with an id of its own. */
    private GroupMessage historyRow(final String groupId, final long size)
    {
        final GroupMessage m = new GroupMessage();
        m.id = nextRowId++;
        m.group_identifier = groupId;
        m.msg_id_hash = hex(newFileId());
        m.direction = 0;
        m.was_synced = true;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        m.file_name = "file " + m.id + ".bin";
        m.filesize = size;
        device.rows.add(m);
        return m;
    }

    private List<GroupMessage> historyRows(final String groupId, final int n)
    {
        final List<GroupMessage> out = new ArrayList<>();
        for (int i = 0; i < n; i++)
        {
            out.add(historyRow(groupId, CHUNKED));
        }
        return out;
    }

    /**
     * GroupFileRecordClient.asks (GRP-28, rule 5): whether a row asks for its bytes by itself now, so one of the rows
     * of the history of its chat that come. Reached by its name: missing, it fails as an assertion that names it.
     */
    private static boolean asks(final GroupMessage row)
    {
        final Method method;
        try
        {
            method = GroupFileRecordClient.class.getDeclaredMethod("asks", GroupMessage.class);
        }
        catch (NoSuchMethodException e)
        {
            throw new AssertionError("no GroupFileRecordClient.asks (DESIGN-ngc-signed-history-sync.md section 12"
                                     + " rule 5)");
        }
        method.setAccessible(true);
        try
        {
            return (Boolean) method.invoke(null, row);
        }
        catch (InvocationTargetException e)
        {
            final Throwable cause = e.getCause();
            if (cause instanceof RuntimeException)
            {
                throw (RuntimeException) cause;
            }
            if (cause instanceof Error)
            {
                throw (Error) cause;
            }
            throw new AssertionError(cause);
        }
        catch (IllegalAccessException e)
        {
            throw new AssertionError(e);
        }
    }

    /** A restart: the count of the run goes; what the device keeps, as g_opts keeps it, stays. */
    private void restart()
    {
        GroupFileRecordClient.useForTest(device);
    }

    /**
     * NgcGroupFileTransfer.beginTakes (GRP-28, rule 5): whether a BEGIN takes the row it names, a row of the history
     * only when it asked here. Reached by its name: missing, it fails as an assertion that names it.
     */
    private static boolean beginTakes(final GroupMessage row)
    {
        final Method method;
        try
        {
            method = NgcGroupFileTransfer.class.getDeclaredMethod("beginTakes", GroupMessage.class);
        }
        catch (NoSuchMethodException e)
        {
            throw new AssertionError("no NgcGroupFileTransfer.beginTakes (DESIGN-ngc-signed-history-sync.md section"
                                     + " 12 rule 5)");
        }
        method.setAccessible(true);
        try
        {
            return (Boolean) method.invoke(null, row);
        }
        catch (InvocationTargetException e)
        {
            final Throwable cause = e.getCause();
            if (cause instanceof RuntimeException)
            {
                throw (RuntimeException) cause;
            }
            if (cause instanceof Error)
            {
                throw (Error) cause;
            }
            throw new AssertionError(cause);
        }
        catch (IllegalAccessException e)
        {
            throw new AssertionError(e);
        }
    }

    private int take(final String sender, final GroupFileRecord.Record r)
    {
        return GroupFileRecordClient.take(GROUP_NUMBER, GROUP, sender, r, NOW_MS);
    }

    /** A record that comes at {@code nowMs}, by the clock of the client's catch-up too. */
    private static int takeAt(final NgcHistoryCatchUpTest.Phone phone, final String sender,
                              final GroupFileRecord.Record r, final long nowMs)
    {
        phone.nowMs = nowMs;
        return GroupFileRecordClient.take(GROUP_NUMBER, GROUP, sender, r, nowMs);
    }

    /**
     * KHANDAQ (GRP-28, docs/NETWORK.md rule 74): the group's privacy reads as private, where no record of the 130
     * minutes is taken, and a catch-up there asked OTHER with the long form {@code waitedSeconds} before NOW_MS, from a
     * day back: the newest row here less 5 minutes (NgcHistoryCatchUp.privateSince). The catch-up is the client's own,
     * on the thread and the clock of {@code Phone}.
     */
    private NgcHistoryCatchUpTest.Phone askedPrivately(final long waitedSeconds)
    {
        device.privateGroup = true;
        device.takesRecent = false;
        final NgcHistoryCatchUpTest.Phone phone = new NgcHistoryCatchUpTest.Phone();
        phone.isPublic = false;
        phone.isPrivate = true;
        phone.online.add(OTHER);
        phone.known.add(OTHER);
        phone.newestMs = (NOW_MS / 1000L - 24L * 3_600L + 5L * 60L) * 1000L;
        final long askedMs = NOW_MS - waitedSeconds * 1000L;
        phone.nowMs = askedMs - NgcHistoryCatchUpClient.START_DELAY_MS;
        NgcHistoryCatchUpClient.useForTest(phone);
        NgcHistoryCatchUpClient.requested(GROUP);
        phone.runUntil(askedMs);
        assertEquals(1, phone.asked.size());
        assertEquals(NOW_MS / 1000L - 24L * 3_600L, (long) phone.asked.get(0)[2]);
        phone.runUntil(NOW_MS);
        return phone;
    }

    private static final class Made
    {
        final byte[] fileId;
        final String fileIdHex;
        final byte[] sha256;
        final byte[] sig;
        final GroupFileRecord.Record record;

        Made(final byte[] fileId, final byte[] sha256, final byte[] sig, final GroupFileRecord.Record record)
        {
            this.fileId = fileId;
            this.fileIdHex = hex(fileId).toUpperCase(Locale.ROOT);
            this.sha256 = sha256;
            this.sig = sig;
            this.record = record;
        }
    }

    private byte[] newFileId()
    {
        final byte[] id = new byte[32];
        random.nextBytes(id);
        // Never the id of a circle (BeginTail.CIRCLE_MAGIC).
        id[0] = (byte) 0x5A;
        return id;
    }

    private Made signed(final String author, final KeyPair pair, final String name, final long size,
                        final byte[] tail, final long ts)
    {
        return signed(author, pair, name, size, tail, ts, sha256(utf8("bytes of " + name + random.nextLong())));
    }

    private Made signed(final String author, final KeyPair pair, final String name, final long size,
                        final byte[] tail, final long ts, final byte[] fileSha256)
    {
        final byte[] fileId = newFileId();
        final byte[] pre = GroupFileSignature.preimage(NgcHskStore.fromHex(GROUP), NgcHskStore.fromHex(author), fileId,
                                                       ts, size, fileSha256, utf8(name), tail);
        assertNotNull(pre);
        final byte[] sig = jdkSign(pair, pre);
        final byte[] p = GroupFileRecord.packet(fileId, NgcHskStore.fromHex(author), ts, AUTHOR_NAME,
                                                GroupFileRecord.FLAG_SIGNED, size, fileSha256, sig, utf8(name),
                                                sha256(tail), tail);
        assertNotNull(p);
        final GroupFileRecord.Record r = GroupFileRecord.read(p, p.length);
        assertNotNull(r);
        return new Made(fileId, fileSha256, sig, r);
    }

    /** The same record with its tail withheld, as a new member's session sends it. */
    private static Made withheld(final Made m)
    {
        final GroupFileRecord.Record s = m.record;
        final byte[] p = GroupFileRecord.packet(s.fileId, s.authorPub, s.ts, s.authorName,
                                                GroupFileRecord.FLAG_SIGNED | GroupFileRecord.FLAG_WITHHELD, s.size,
                                                s.sha256, s.sig, s.name, s.tailSha256, new byte[0]);
        assertNotNull(p);
        final GroupFileRecord.Record r = GroupFileRecord.read(p, p.length);
        assertNotNull(r);
        return new Made(m.fileId, m.sha256, m.sig, r);
    }

    /** The same record of a member that says it holds the file (bit 1). */
    private static Made holding(final Made m)
    {
        final GroupFileRecord.Record s = m.record;
        final byte[] p = GroupFileRecord.packet(s.fileId, s.authorPub, s.ts, s.authorName,
                                                GroupFileRecord.FLAG_SIGNED | GroupFileRecord.FLAG_HOLDS, s.size,
                                                s.sha256, s.sig, s.name, s.tailSha256, s.tail);
        assertNotNull(p);
        final GroupFileRecord.Record r = GroupFileRecord.read(p, p.length);
        assertNotNull(r);
        assertTrue(r.holds());
        return new Made(m.fileId, m.sha256, m.sig, r);
    }

    private Made unsigned(final String author, final String name, final long size, final long ts)
    {
        return unsigned(author, name, size, ts, newFileId());
    }

    private Made unsigned(final String author, final String name, final long size, final long ts,
                          final byte[] fileId)
    {
        final byte[] p = GroupFileRecord.packet(fileId, NgcHskStore.fromHex(author), ts, AUTHOR_NAME, 0, size, null,
                                                null, utf8(name), sha256(new byte[0]), new byte[0]);
        assertNotNull(p);
        final GroupFileRecord.Record r = GroupFileRecord.read(p, p.length);
        assertNotNull(r);
        return new Made(fileId, null, null, r);
    }

    /** A record nobody signed of a file whose BEGIN has {@code tail}, with the flags given (bit 2: withheld). */
    private Made unsignedOf(final String author, final String name, final long size, final long ts, final byte[] tail,
                            final int flags)
    {
        final byte[] fileId = newFileId();
        final boolean withheld = (flags & GroupFileRecord.FLAG_WITHHELD) != 0;
        final byte[] p = GroupFileRecord.packet(fileId, NgcHskStore.fromHex(author), ts, AUTHOR_NAME, flags, size, null,
                                                null, utf8(name), sha256(tail), withheld ? new byte[0] : tail);
        assertNotNull(p);
        final GroupFileRecord.Record r = GroupFileRecord.read(p, p.length);
        assertNotNull(r);
        assertEquals(withheld, r.withheld());
        return new Made(fileId, null, null, r);
    }

    /**
     * A BEGIN of v1 of the file from the member of {@code fromKey}, as NgcGroupFileTransfer.handleBegin takes it
     * first: its tail kept for the run, and the offer kept for the 02 52 that follows it.
     */
    private static void begins(final String fromKey, final byte[] fileId, final String name, final long size,
                               final byte[] tail)
    {
        final byte[] p = GroupFileSignatureTest.begin(fileId, TS, utf8(name), size, tail);
        BeginTail.keep(hex(fileId).toUpperCase(Locale.ROOT), BeginTail.of(p, p.length));
        GroupFileSignature.onOffer(GROUP, fromKey, GroupFileSignature.ofBegin(p, p.length), System.currentTimeMillis());
    }

    /** The row as the database gives it back once the app starts again: each column (GroupMessage.deep_copy). */
    private static GroupMessage readBack(final GroupMessage m)
    {
        try
        {
            final Method copy = GroupMessage.class.getDeclaredMethod("deep_copy", GroupMessage.class);
            copy.setAccessible(true);
            return (GroupMessage) copy.invoke(null, m);
        }
        catch (ReflectiveOperationException e)
        {
            throw new AssertionError(e);
        }
    }

    /** Runs {@code body} with the table of the tails of rows (GroupFileTailBook) on SQLite, in memory. */
    private static void withTailBook(final Runnable body)
    {
        final Connection saved = OrmaDatabase.sqldb;
        final SQLiteDatabase db = SQLiteDatabase.create(null);
        try
        {
            OrmaDatabase.sqldb = SqliteJdbcForTest.connection(db, () -> {
            });
            db.execSQL(GroupFileTailBook.SCHEMA_SQL);
            body.run();
        }
        finally
        {
            OrmaDatabase.sqldb = saved;
            db.close();
        }
    }

    /** A member's row of a file here, of the history or live, without its bytes unless a test puts them. */
    private GroupMessage theirRow(final String author, final String fileIdHex, final String name, final long size,
                                  final int syncType)
    {
        final GroupMessage m = new GroupMessage();
        m.id = 1000L + device.rows.size();
        m.direction = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        m.group_identifier = GROUP.toLowerCase(Locale.ROOT);
        m.tox_group_peer_pubkey = author;
        m.msg_id_hash = fileIdHex;
        m.file_name_came = name;
        m.file_name = "kept-" + name;
        m.path_name = "/files/" + m.group_identifier + "/";
        m.filename_fullpath = m.path_name + m.file_name;
        m.filesize = size;
        m.was_synced = syncType != TRIFA_SYNC_TYPE_NONE.value;
        m.TRIFA_SYNC_TYPE = syncType;
        device.rows.add(m);
        return m;
    }

    /** A holder whose device says yes to all of rule 7 but what the row keeps: the file here whole, taken, named. */
    private static final class HoldsAll implements GroupFileHolderServe.Device
    {
        static final String ASKER = "C9".repeat(32);
        GroupMessage row;
        /** What it did with a request: hashed, served, or answered as the file's author. */
        final List<String> done = new ArrayList<>();

        @Override
        public String groupId(final long groupNumber)
        {
            return GROUP;
        }

        @Override
        public String memberKey(final long groupNumber, final long peerId)
        {
            return ASKER;
        }

        @Override
        public String ourKey(final long groupNumber)
        {
            return SELF;
        }

        @Override
        public GroupMessage row(final String groupId, final String fileIdHex)
        {
            return (row != null && fileIdHex.equalsIgnoreCase(row.msg_id_hash)) ? row : null;
        }

        @Override
        public boolean whole(final GroupMessage r)
        {
            return true;
        }

        @Override
        public boolean deleted(final GroupMessage r)
        {
            return false;
        }

        @Override
        public boolean ends(final GroupMessage r)
        {
            return false;
        }

        @Override
        public boolean takes(final GroupMessage r)
        {
            return true;
        }

        @Override
        public byte[] signedName(final String groupId, final GroupMessage r)
        {
            return utf8(r.file_name_came);
        }

        @Override
        public byte[] tail(final String groupId, final GroupMessage r)
        {
            // As the app reads it.
            return GroupFileHolderServe.APP.tail(groupId, r);
        }

        @Override
        public boolean hash(final GroupMessage r, final byte[] sha256, final GroupFileHolderServe.Hashed then)
        {
            done.add("hash");
            return false;
        }

        @Override
        public void asAuthor(final long groupNumber, final long peerId, final byte[] request, final int length)
        {
            done.add("author");
        }

        @Override
        public void serve(final GroupMessage r, final long peerId, final boolean[] wanted)
        {
            done.add("serve");
        }

        @Override
        public boolean serving(final GroupMessage r, final long peerId)
        {
            return false;
        }

        /** KHANDAQ (GRP-28, docs/NETWORK.md rule 74): a public group, where rule 7 weighs no first sight. */
        @Override
        public boolean privateGroup(final long groupNumber)
        {
            return false;
        }

        @Override
        public boolean visible(final String groupId)
        {
            return false;
        }

        @Override
        public long firstSeenMs(final String groupId, final String memberKey)
        {
            return 0L;
        }

        @Override
        public boolean banned(final String groupId, final String memberKey)
        {
            return false;
        }

        @Override
        public long privateRuleSince()
        {
            return 0L;
        }
    }

    /** What this device does and knows, kept in memory. */
    private static final class FakeDevice implements GroupFileRecordClient.Device
    {
        String ourKey = SELF;
        final Set<String> muted = new HashSet<>();
        int session = NewMemberHistory.ACCEPT_TODAY;
        boolean sessionTakes = true;
        int sessionRecords = 0;
        boolean takesRecent = true;
        final Set<String> deleted = new HashSet<>();
        /** The files that the group's moderation keeps out, and what each record asked of it. */
        final Set<String> keptOut = new HashSet<>();
        final List<String> moderationAsked = new ArrayList<>();
        final List<GroupMessage> rows = new ArrayList<>();
        final Set<Long> bytesHere = new HashSet<>();
        final Set<Long> receiving = new HashSet<>();
        final Map<Long, byte[]> hashes = new HashMap<>();
        boolean takes = true;
        boolean fits = true;
        boolean viewing = false;
        boolean storeFails = false;
        boolean writeFails = false;
        final List<Integer> booked = new ArrayList<>();
        final List<GroupMessage> placed = new ArrayList<>();
        final List<GroupMessage> updated = new ArrayList<>();
        /** What each row stored, then each row updated, would be drawn with before its bytes at that moment. */
        final List<BeginTail.Tail> drawnAtStore = new ArrayList<>();
        final List<BeginTail.Tail> drawnAtUpdate = new ArrayList<>();
        final Map<Long, byte[]> written = new HashMap<>();
        final List<GroupMessage> told = new ArrayList<>();
        final List<GroupMessage> fetched = new ArrayList<>();
        final List<GroupMessage> sourced = new ArrayList<>();
        /** The rows the person tapped, and those that stopped or were given up, by id (GRP-28, rule 5). */
        final Set<Long> tapped = new HashSet<>();
        final Set<Long> stopped = new HashSet<>();
        final Set<Long> givenUp = new HashSet<>();
        /** The rows that asked here, by id: kept over a restart, as g_opts keeps them. */
        final Set<Long> askedHere = new HashSet<>();
        /** The rows that wait for a tap from now on, in order. */
        final List<GroupMessage> waited = new ArrayList<>();
        /** The files, by id in lower case, whose row waits for a tap from its record on. */
        final Set<String> waitingFromRecord = new HashSet<>();
        /** The sender and the age of each record that verified. */
        final List<String> proved = new ArrayList<>();
        /**
         * KHANDAQ (GRP-28, docs/NETWORK.md rule 74): the group's privacy reads as private; its catch-ups and their
         * windows are the client's own (NgcHistoryCatchUpClient), as the app reads them.
         */
        boolean privateGroup = false;
        /** The senders of the records of its long catch-up that verified, in order. */
        final List<String> privateCame = new ArrayList<>();

        @Override
        public String ourKey(final long groupNumber)
        {
            return ourKey;
        }

        @Override
        public boolean mutedOrKicked(final String groupId, final String memberKey)
        {
            return muted.contains(memberKey);
        }

        @Override
        public int session(final String groupId, final String senderKey, final long tsSeconds)
        {
            return session;
        }

        @Override
        public boolean sessionTakes(final String groupId, final String senderKey)
        {
            if (sessionTakes)
            {
                sessionRecords++;
            }
            return sessionTakes;
        }

        @Override
        public boolean takesRecent(final long groupNumber, final boolean sessionRow)
        {
            return takesRecent;
        }

        @Override
        public boolean deleted(final String groupId, final String authorKey, final String fileIdHex)
        {
            return deleted.contains(fileIdHex);
        }

        @Override
        public boolean keptOut(final String groupId, final String authorKey, final String fileIdHex,
                               final long tsSeconds)
        {
            moderationAsked.add(authorKey.toUpperCase(Locale.ROOT) + " " + fileIdHex + " " + tsSeconds);
            return keptOut.contains(fileIdHex);
        }

        @Override
        public List<GroupMessage> rowsOf(final String groupId, final String fileIdHex)
        {
            final List<GroupMessage> out = new ArrayList<>();
            for (GroupMessage m : rows)
            {
                if (fileIdHex.equalsIgnoreCase(m.msg_id_hash))
                {
                    out.add(m);
                }
            }
            return out;
        }

        @Override
        public boolean bytesHere(final GroupMessage row)
        {
            return bytesHere.contains(row.id);
        }

        @Override
        public boolean receiving(final GroupMessage row)
        {
            return receiving.contains(row.id);
        }

        @Override
        public boolean takes(final GroupMessage row, final long size)
        {
            return takes;
        }

        @Override
        public boolean fits(final String groupId, final int bytes)
        {
            return fits;
        }

        @Override
        public void booked(final String groupId, final int bytes)
        {
            booked.add(bytes);
        }

        @Override
        public String peerName(final String groupId, final String authorKey, final String nameCame)
        {
            return "known:" + nameCame;
        }

        @Override
        public int role(final long groupNumber, final String authorKey)
        {
            return 2;
        }

        @Override
        public String localName(final String displayName, final String groupId)
        {
            return "kept-" + displayName;
        }

        @Override
        public String text(final String displayName, final long size)
        {
            return displayName + "|" + size;
        }

        @Override
        public boolean viewing(final String groupId)
        {
            return viewing;
        }

        @Override
        public long store(final GroupMessage m, final boolean viewing)
        {
            if (storeFails)
            {
                return -1L;
            }
            rows.add(m);
            placed.add(m);
            drawnAtStore.add(BeginTail.drawn(m.msg_id_hash, m.file_tail_sha256));
            return rows.size();
        }

        @Override
        public void place(final GroupMessage row, final String displayName)
        {
            row.file_name = "placed-" + displayName;
            row.filename_fullpath = row.path_name + row.file_name;
        }

        @Override
        public void update(final GroupMessage row)
        {
            updated.add(row);
            drawnAtUpdate.add(BeginTail.drawn(row.msg_id_hash, row.file_tail_sha256));
        }

        @Override
        public boolean write(final GroupMessage row, final byte[] bytes)
        {
            if (writeFails)
            {
                return false;
            }
            written.put(row.id, bytes);
            return true;
        }

        @Override
        public void whenHashed(final GroupMessage row, final byte[] sha256, final Runnable then)
        {
            if (java.util.Arrays.equals(hashes.get(row.id), sha256))
            {
                then.run();
            }
        }

        @Override
        public void tell(final GroupMessage m, final long rowId, final String displayName)
        {
            told.add(m);
        }

        @Override
        public void fetch(final GroupMessage m)
        {
            fetched.add(m);
        }

        // What the count of the rows of the history that come asks (GRP-28, rule 5). No @Override: the tests build on
        // the code before it too.
        public GroupMessage row(final String groupId, final String msgIdHash)
        {
            for (final GroupMessage m : rows)
            {
                if (groupId.equalsIgnoreCase(m.group_identifier) && msgIdHash.equalsIgnoreCase(m.msg_id_hash))
                {
                    return m;
                }
            }
            return null;
        }

        public boolean tapped(final GroupMessage row)
        {
            return tapped.contains(row.id);
        }

        public boolean stopped(final GroupMessage row)
        {
            return stopped.contains(row.id);
        }

        public boolean givenUp(final GroupMessage row)
        {
            return givenUp.contains(row.id);
        }

        public void waitsForTap(final GroupMessage row)
        {
            waited.add(row);
        }

        public boolean askedHere(final GroupMessage row)
        {
            return askedHere.contains(row.id);
        }

        public void asked(final GroupMessage row)
        {
            askedHere.add(row.id);
        }

        // Whether a row waits for a tap from its record on (GRP-28, rule 5). No @Override: the tests build on the code
        // before it too.
        public boolean waitsFromItsRecord(final GroupMessage row)
        {
            return waitingFromRecord.contains(row.msg_id_hash.toLowerCase(Locale.ROOT));
        }

        @Override
        public void sourceCame(final GroupMessage row)
        {
            sourced.add(row);
        }

        @Override
        public void proved(final String groupId, final String senderKey, final long ageSeconds)
        {
            assertEquals(GROUP, groupId);
            proved.add(senderKey + " " + ageSeconds);
        }

        @Override
        public boolean takesPrivate(final long groupNumber, final String groupId, final String senderKey,
                                    final long tsSeconds)
        {
            assertEquals(GROUP_NUMBER, groupNumber);
            return privateGroup && NgcHistoryCatchUpClient.takesPrivate(groupId, senderKey, tsSeconds);
        }

        @Override
        public void privateRowCame(final String groupId, final String senderKey)
        {
            assertEquals(GROUP, groupId);
            privateCame.add(senderKey);
            NgcHistoryCatchUpClient.privateRowCame(groupId, senderKey);
        }
    }
}
