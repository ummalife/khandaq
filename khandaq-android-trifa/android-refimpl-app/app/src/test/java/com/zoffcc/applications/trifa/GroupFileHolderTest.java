package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;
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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static com.zoffcc.applications.trifa.GroupFileHolderServe.AUTHOR;
import static com.zoffcc.applications.trifa.GroupFileHolderServe.CHUNKS;
import static com.zoffcc.applications.trifa.GroupFileHolderServe.JOINS;
import static com.zoffcc.applications.trifa.GroupFileHolderServe.NONE;
import static com.zoffcc.applications.trifa.GroupFileHolderServe.SERVING_OTHER;
import static com.zoffcc.applications.trifa.GroupFileHolderServe.SERVING_THIS;
import static com.zoffcc.applications.trifa.GroupFileHolderServe.WHOLE;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.FILE_ID;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.FILE_TS;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.PHOTO_TAIL;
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
 * KHANDAQ (task 41, DESIGN-ngc-signed-history-sync.md section 12 rules 6 and 7): the request to a member that holds
 * another member's file, 02 54, and that member's answer. Its bytes are those of the shared vectors
 * (ngc_histsync_vectors.py, holder-request-*), a holder reads it as the holder-read cases say and answers as the
 * holder-serve cases say, and its serve goes as rule 7 says: one member's file at a time, the whole file twice a day
 * to a member, bytes this run did not hash hashed first, under the BEGIN the author sent.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GroupFileHolderTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String GROUP = GroupFileSignatureTest.GROUP;
    private static final long GROUP_NUMBER = 7L;
    private static final String AUTHOR_KEY = GroupFileSignatureTest.AUTHOR;
    private static final String SELF = GroupFileSignatureTest.SELF;
    private static final long ASKER_PEER = 11L;
    private static final String ASKER = "C9".repeat(32);
    private static final long OTHER_PEER = 12L;
    private static final String OTHER = "D4".repeat(32);
    private static final long SELF_PEER = 13L;
    private static final String FILE_HEX = hex(FILE_ID).toUpperCase(Locale.ROOT);
    /** 11 chunks of 36,952 bytes, the last one short. */
    private static final long SIZE = 400_000L;
    private static final int CHUNKS_OF_200_MIB = 5_676;
    private static final byte[] NAME = utf8("photo_20261222_101500.jpg");

    private final Stub stub = new Stub();
    private final Map<String, String> tails = new HashMap<>();

    @Before
    public void setUp()
    {
        stub.row = theirs(System.currentTimeMillis() / 1000L - 3600L);
        GroupFileHolderServe.useForTest(stub);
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
        GroupFileHolderServe.useForTest(null);
        GroupFileSignature.useForTest(null, null, null, null);
        GroupFileTails.useForTest(null);
    }

    @Test
    public void the_requests_to_a_holder_are_those_of_the_shared_vectors()
    {
        final byte[] whole = GroupFileHolderRequest.packet(FILE_ID, new int[0]);
        assertNotNull(whole);
        assertEquals(44, whole.length);
        assertEquals("24e90545ebde9cc803d240fa56a60b737f551ce93721ecfd57f5172d2df279c7", hex(sha256(whole)));
        final byte[] chunks = GroupFileHolderRequest.packet(FILE_ID, new int[]{0, 7, 300, CHUNKS_OF_200_MIB - 1});
        assertNotNull(chunks);
        assertEquals(60, chunks.length);
        assertEquals("da30b83a99907c0b34baa95bfdbc68f3139eb9e08117f0f05acb68090d408310", hex(sha256(chunks)));
        final byte[] most = GroupFileHolderRequest.packet(FILE_ID, range(GroupFileHolderRequest.LISTED_MAX));
        assertNotNull(most);
        assertEquals(1_068, most.length);
        assertEquals("559eedaacd861cc0c5d60fc7b55489a0cee1ff5b1913493a331cd09081147722", hex(sha256(most)));

        // The bytes of a 01 14 in its list form, of the version 02 and the id 54.
        assertEquals(0x02, whole[6]);
        assertEquals(0x54, whole[7]);
        assertArrayEquals(FILE_ID, Arrays.copyOfRange(whole, 8, 40));
        assertEquals(4, ByteBuffer.wrap(chunks, 40, 4).getInt());
        assertEquals(300, ByteBuffer.wrap(chunks, 52, 4).getInt());

        // No request a reader drops is built: more than 256 chunks, a chunk below 0, a file_id of another length.
        assertNull(GroupFileHolderRequest.packet(FILE_ID, range(GroupFileHolderRequest.LISTED_MAX + 1)));
        assertNull(GroupFileHolderRequest.packet(FILE_ID, new int[]{3, -1}));
        assertNull(GroupFileHolderRequest.packet(Arrays.copyOf(FILE_ID, 31), new int[0]));
        assertNull(GroupFileHolderRequest.packet(FILE_ID, null));

        // The chunks a file misses go 256 a request, in their order.
        final byte[][] parts = GroupFileHolderRequest.packets(FILE_ID, range(600));
        assertEquals(3, parts.length);
        assertArrayEquals(most, parts[0]);
        assertEquals(44 + 4 * 256, parts[1].length);
        assertEquals(256, ByteBuffer.wrap(parts[1], 44, 4).getInt());
        assertEquals(44 + 4 * 88, parts[2].length);
        assertEquals(0, GroupFileHolderRequest.packets(FILE_ID, new int[0]).length);

        // A 02 54 is none of the packets that share its magic and version.
        assertTrue(GroupFileHolderRequest.isHolderRequest(whole, whole.length));
        assertFalse(GroupFileRecord.isFileRecord(whole, whole.length));
        assertFalse(GroupFileSignature.isFileSignature(whole, whole.length));
        final byte[] record = Arrays.copyOf(whole, whole.length);
        record[7] = GroupFileRecord.NGC_PKT_FILE_RECORD;
        assertFalse(GroupFileHolderRequest.isHolderRequest(record, record.length));
        final byte[] request = Arrays.copyOf(whole, whole.length);
        request[6] = NgcGroupFileTransfer.VERSION_V1;
        request[7] = NgcGroupFileTransfer.PKT_FILE_REQUEST;
        assertFalse(GroupFileHolderRequest.isHolderRequest(request, request.length));
        assertArrayEquals(FILE_ID, GroupFileHolderRequest.fileId(whole, whole.length));
        assertNull(GroupFileHolderRequest.fileId(whole, 43));
    }

    @Test
    public void a_holder_reads_what_each_request_asks_as_the_holder_read_cases_say()
    {
        assertRead("holder-read-whole", GroupFileHolderRequest.packet(FILE_ID, new int[0]), CHUNKS_OF_200_MIB,
                   GroupFileHolderRequest.WHOLE);
        assertRead("holder-read-chunks",
                   GroupFileHolderRequest.packet(FILE_ID, new int[]{CHUNKS_OF_200_MIB - 1, 7, 7, 0}),
                   CHUNKS_OF_200_MIB, new int[]{0, 7, CHUNKS_OF_200_MIB - 1});
        assertRead("holder-read-past-the-file", GroupFileHolderRequest.packet(FILE_ID, new int[]{3, 9}), 5,
                   new int[]{3});
        assertRead("holder-read-none-of-the-file", GroupFileHolderRequest.packet(FILE_ID, new int[]{9}), 5, null);
        assertRead("holder-read-byte-after",
                   Arrays.copyOf(GroupFileHolderRequest.packet(FILE_ID, new int[0]), 45), 5, null);
        assertRead("holder-read-257", listed(257, range(257)), CHUNKS_OF_200_MIB, null);
        assertRead("holder-read-short", listed(3, new int[]{0, 1}), 5, null);
        final byte[] bitmap = listed(5, new int[0]);
        assertRead("holder-read-bitmap", Arrays.copyOf(bitmap, bitmap.length + 1), 5, null);
        // The last case's byte, as the bitmap of an Android up to 0.2.56 sets it: dropped all the same.
        final byte[] bits = Arrays.copyOf(bitmap, bitmap.length + 1);
        bits[bitmap.length] = 0x1f;
        assertNull(GroupFileHolderRequest.read(bits, bits.length, 5));
        // A count with its high bit set is no count of 1 to 256.
        assertNull(GroupFileHolderRequest.read(listed(0x80000001, new int[]{0}), 48, 5));
    }

    @Test
    public void a_holder_answers_as_the_holder_serve_cases_say()
    {
        assertAnswer("holder-serve-whole", serveCase(), WHOLE);
        GroupFileHolderServe.Case c = serveCase();
        c.alone = false;
        assertAnswer("holder-serve-to-the-group", c, NONE);
        c = serveCase();
        c.own = true;
        assertAnswer("holder-serve-own-file", c, AUTHOR);
        c = serveCase();
        c.own = true;
        c.alone = false;
        assertAnswer("holder-serve-own-file-to-the-group", c, NONE);
        c = serveCase();
        c.signature = false;
        assertAnswer("holder-serve-no-signature", c, NONE);
        c = serveCase();
        c.hash = false;
        assertAnswer("holder-serve-other-hash", c, NONE);
        c = serveCase();
        c.ageSeconds = GroupFileHolderServe.DAY_SECONDS;
        assertAnswer("holder-serve-a-day-old", c, NONE);
        c = serveCase();
        c.ageSeconds = GroupFileHolderServe.DAY_SECONDS - 1L;
        assertAnswer("holder-serve-almost-a-day", c, WHOLE);
        c = serveCase();
        c.privateFile = true;
        assertAnswer("holder-serve-private", c, NONE);
        c = serveCase();
        c.deleted = true;
        assertAnswer("holder-serve-deleted", c, NONE);
        c = serveCase();
        c.restored = true;
        assertAnswer("holder-serve-restored", c, NONE);
        // KHANDAQ (docs/AUTO-DELETE.md section 8, rule 1): the case's end_left, read as AutoDeleteGroup.serves does.
        final long now = System.currentTimeMillis();
        c = serveCase();
        c.ends = !AutoDelete.serves(now + 60_000L, now);
        assertAnswer("holder-serve-ending", c, NONE);
        c = serveCase();
        c.ends = !AutoDelete.serves(now - 1_000L, now);
        assertAnswer("holder-serve-ended", c, NONE);
        c = serveCase();
        c.ends = !AutoDelete.serves(now + 61_000L, now);
        assertAnswer("holder-serve-ends-later", c, WHOLE);
        c = serveCase();
        c.takes = false;
        assertAnswer("holder-serve-setting", c, NONE);
        c = serveCase();
        c.serving = SERVING_OTHER;
        assertAnswer("holder-serve-busy", c, NONE);
        c = serveCase();
        c.wholeSent = 1;
        assertAnswer("holder-serve-second-whole", c, WHOLE);
        c = serveCase();
        c.wholeSent = 2;
        assertAnswer("holder-serve-third-whole", c, NONE);
        c = serveCase();
        c.asksWhole = false;
        c.wholeSent = 1;
        assertAnswer("holder-serve-chunks", c, CHUNKS);
        c = serveCase();
        c.asksWhole = false;
        assertAnswer("holder-serve-chunks-first", c, NONE);
        c = serveCase();
        c.asksWhole = false;
        c.serving = SERVING_THIS;
        c.wholeSent = 1;
        assertAnswer("holder-serve-chunks-join", c, JOINS);
    }

    /**
     * KHANDAQ (GRP-28, docs/NETWORK.md rule 74, section 12 rule 7): in a group whose privacy reads as private and whose
     * history for new members it does not hold Visible, a holder and the author answer a 02 54 only from a member they
     * first saw there before the file's signed ts and do not hold banned, for a file signed after the time this device
     * first ran with that condition, as the holder-serve cases of a private group say, through the paths of a 02 54.
     */
    @Test
    public void a_holder_and_the_author_answer_in_a_private_group_as_the_holder_serve_cases_say()
    {
        assertEquals("holder-serve-private-group", "whole", new Weighed().answer());
        assertEquals("holder-serve-private-group-seen-at", "none", new Weighed().seenBefore(0L).answer());
        assertEquals("holder-serve-private-group-late", "none", new Weighed().seenBefore(-1L).answer());
        assertEquals("holder-serve-private-group-unseen", "none", new Weighed().seenBefore(null).answer());
        assertEquals("holder-serve-private-group-banned", "none", new Weighed().banned().answer());
        assertEquals("holder-serve-private-group-pre-rule", "whole",
                     new Weighed().seenBefore(null).ruleBefore(-60L).answer());
        assertEquals("holder-serve-private-group-rule-at", "whole",
                     new Weighed().seenBefore(null).ruleBefore(0L).answer());
        assertEquals("holder-serve-private-group-visible", "whole", new Weighed().visible().seenBefore(null).answer());
        assertEquals("holder-serve-public-group-unseen", "whole", new Weighed().inPublic().seenBefore(null).answer());
        assertEquals("holder-serve-own-private-seen", "author", new Weighed().own().answer());
        assertEquals("holder-serve-own-private-unseen", "none", new Weighed().own().seenBefore(null).answer());
        assertEquals("holder-serve-own-private-seen-at", "none", new Weighed().own().seenBefore(0L).answer());
        assertEquals("holder-serve-own-private-banned", "none", new Weighed().own().banned().answer());
        assertEquals("holder-serve-own-private-pre-rule", "author",
                     new Weighed().own().seenBefore(null).ruleBefore(-60L).answer());
        assertEquals("holder-serve-own-private-visible", "author",
                     new Weighed().own().visible().seenBefore(null).answer());
        // A ban counts in a private group alone, as the first sight does.
        assertEquals("whole", new Weighed().inPublic().banned().answer());
    }

    /** KHANDAQ (GRP-28, rule 7): the first sight comes before the file's signed second, to the millisecond. */
    @Test
    public void in_a_private_group_a_member_first_seen_in_the_second_of_the_file_is_not_seen_before_it()
    {
        final long ts = System.currentTimeMillis() / 1000L - 3_600L;
        final long ruleSince = ts - 7L * GroupFileHolderServe.DAY_SECONDS;
        assertEquals("none", askedIn(theirs(ts), true, false, ts * 1000L, false, ruleSince));
        assertEquals("none", askedIn(theirs(ts), true, false, ts * 1000L + 999L, false, ruleSince));
        assertEquals("whole", askedIn(theirs(ts), true, false, ts * 1000L - 1L, false, ruleSince));
        assertEquals("none", askedIn(ours(ts), true, false, ts * 1000L + 999L, false, ruleSince));
        assertEquals("author", askedIn(ours(ts), true, false, ts * 1000L - 1L, false, ruleSince));
        // Its bit 1 in a record says whether it holds the file, whoever asks (GroupFileRecordServer).
        stub.reset();
        stub.privateGroup = true;
        final GroupMessage row = theirs(ts);
        GroupFileHolderServe.checked(row);
        assertTrue(GroupFileHolderServe.holds(row, System.currentTimeMillis()));
    }

    /**
     * KHANDAQ (GRP-28, section 12 rule 7, docs/LARGE-FILES.md section 5): the author weighs a REQUEST of its own file,
     * 01 14 or 02 14, as it weighs a 02 54 of it in a private group: a file of v1 by its signed ts, else by the time
     * its row was sent, as its record says; a file of v2, which no one signs, by the time its row was sent.
     */
    @Test
    public void the_author_answers_a_request_in_a_private_group_only_as_rule_7_says() throws Exception
    {
        final long ts = System.currentTimeMillis() / 1000L - 3_600L;
        final long rule = ts - 7L * GroupFileHolderServe.DAY_SECONDS;
        final long seen = (ts - 3_600L) * 1000L;
        final GroupMessage v1 = ours(ts);
        assertTrue("seen before it", authorServes(v1, true, false, seen, false, rule));
        assertFalse("never seen", authorServes(v1, true, false, 0L, false, rule));
        assertFalse("seen in its second", authorServes(v1, true, false, ts * 1000L, false, rule));
        assertFalse("banned", authorServes(v1, true, false, seen, true, rule));
        assertTrue("before the rule", authorServes(v1, true, false, 0L, false, ts + 60L));
        assertTrue("held Visible", authorServes(v1, true, true, 0L, false, rule));
        assertTrue("a public group", authorServes(v1, false, false, 0L, false, rule));
        // One that kept no signature: the time its row was sent.
        final GroupMessage unsigned = ours(0L);
        unsigned.file_sig = null;
        unsigned.sent_timestamp = ts * 1000L + 500L;
        assertTrue(authorServes(unsigned, true, false, ts * 1000L - 1L, false, rule));
        assertFalse(authorServes(unsigned, true, false, ts * 1000L, false, rule));
        // A file of v2.
        final GroupMessage v2 = ours(0L);
        v2.filesize = 300L * 1024L * 1024L;
        v2.file_sig = null;
        v2.file_sha256 = null;
        v2.file_tail_sha256 = null;
        v2.sent_timestamp = ts * 1000L + 500L;
        assertFalse("v2 to a member first seen after it",
                    authorServes(v2, true, false, (ts + 1L) * 1000L, false, rule));
        assertFalse("v2 to a member never seen", authorServes(v2, true, false, 0L, false, rule));
        assertFalse("v2 to a member banned", authorServes(v2, true, false, ts * 1000L - 1L, true, rule));
        assertTrue("v2 to a member first seen before it", authorServes(v2, true, false, ts * 1000L - 1L, false, rule));
        assertTrue("v2 in a group held Visible", authorServes(v2, true, true, 0L, false, rule));
        assertTrue("v2 in a public group", authorServes(v2, false, false, 0L, false, rule));
        assertTrue("v2 before the rule", authorServes(v2, true, false, 0L, false, ts + 1L));
        assertTrue("v2 in the second of the rule", authorServes(v2, true, false, 0L, false, ts));
    }

    /**
     * KHANDAQ (GRP-28, section 12 rule 7): a group this device holds Visible and a public one are served as before, so
     * there it reads nothing rule 7 weighs, neither the first sight of the member that asks, nor a ban, nor the time it
     * first ran with the rule, for a 02 54 or a REQUEST alike; a private group it does not hold Visible reads them.
     */
    @Test
    public void a_group_held_visible_and_a_public_one_read_nothing_rule_7_weighs() throws Exception
    {
        final long ts = System.currentTimeMillis() / 1000L - 3_600L;
        final long rule = ts - 7L * GroupFileHolderServe.DAY_SECONDS;
        assertEquals("whole", new Weighed().visible().seenBefore(null).answer());
        assertEquals("a 02 54 in a group held Visible", 0, stub.weighed);
        assertEquals("whole", new Weighed().inPublic().seenBefore(null).answer());
        assertEquals("a 02 54 in a public group", 0, stub.weighed);
        assertEquals("author", new Weighed().own().visible().seenBefore(null).answer());
        assertEquals("a 02 54 of ours in a group held Visible", 0, stub.weighed);
        assertTrue(authorServes(ours(ts), true, true, 0L, false, rule));
        assertEquals("a REQUEST in a group held Visible", 0, stub.weighed);
        assertTrue(authorServes(ours(ts), false, false, 0L, false, rule));
        assertEquals("a REQUEST in a public group", 0, stub.weighed);
        assertEquals("whole", new Weighed().answer());
        assertTrue("a 02 54 in a private group", stub.weighed > 0);
        assertTrue(authorServes(ours(ts), true, false, (ts - 3_600L) * 1000L, false, rule));
        assertTrue("a REQUEST in a private group", stub.weighed > 0);
    }

    /**
     * KHANDAQ (GRP-28, section 12 rule 7, docs/LARGE-FILES.md section 5): a send of our own file, its first send, a
     * send again or its resume, goes to the members online as the author answers a REQUEST of it: in a group whose
     * privacy reads as private and whose history for new members this device does not hold Visible, a file newer than
     * the rule goes only to a member first seen there before it and not banned. The file's time is its signed ts; for a
     * file of v2, which no one signs, the time its row was sent.
     */
    @Test
    public void our_own_send_goes_only_to_the_members_rule_7_admits() throws Exception
    {
        final long ts = System.currentTimeMillis() / 1000L - 3_600L;
        final long rule = ts - 7L * GroupFileHolderServe.DAY_SECONDS;
        final long[] peers = {21L, 22L, 23L, 24L, 25L, 26L, 27L, 28L};
        // Its row was sent two minutes after the time it signed.
        final GroupMessage v1 = ours(ts);
        v1.sent_timestamp = (ts + 120L) * 1000L;
        weighsMembers(true, false, rule, ts);
        assertArrayEquals("first seen before it, not banned", new long[]{21L, 28L}, sendsTo(v1, peers));
        weighsMembers(true, true, rule, ts);
        assertArrayEquals("held Visible", peers, sendsTo(v1, peers));
        weighsMembers(false, false, rule, ts);
        assertArrayEquals("a public group", peers, sendsTo(v1, peers));
        weighsMembers(true, false, ts + 60L, ts);
        assertArrayEquals("before the rule", peers, sendsTo(v1, peers));
        // A file of v2.
        final GroupMessage v2 = ours(0L);
        v2.filesize = 300L * 1024L * 1024L;
        v2.file_sig = null;
        v2.file_sha256 = null;
        v2.file_tail_sha256 = null;
        v2.sent_timestamp = ts * 1000L + 500L;
        weighsMembers(true, false, rule, ts);
        assertArrayEquals("v2", new long[]{21L, 28L}, sendsTo(v2, peers));
        assertArrayEquals("nobody online", new long[0], sendsTo(v1));
    }

    /**
     * KHANDAQ (GRP-28, section 12 rule 7): the members a send goes to are asked before each of its packets: the time
     * this device first ran with the rule and the first sight of each member, which do not change, are read once in a
     * send; a ban, Visible and the group's privacy count from the next packet. A group held Visible and a public one
     * read nothing rule 7 weighs.
     */
    @Test
    public void our_own_send_reads_the_rule_and_each_first_sight_once_and_the_rest_at_each_packet() throws Exception
    {
        final long ts = System.currentTimeMillis() / 1000L - 3_600L;
        final long[] two = {21L, 22L};
        stub.reset();
        stub.privateGroup = true;
        stub.ruleSince = ts - 7L * GroupFileHolderServe.DAY_SECONDS;
        member(21L, "B1", (ts - 3_600L) * 1000L);
        member(22L, "B2", (ts - 60L) * 1000L);
        final Object send = ownSend(ours(ts));
        for (int packet = 0; packet < 3; packet++)
        {
            assertArrayEquals(two, of(send, two));
        }
        assertEquals("the time of the rule", 1, stub.ruleReads);
        assertEquals("each first sight", 2, stub.seenReads);
        assertEquals("a ban at each packet", 6, stub.banReads);
        stub.banned.add("B2".repeat(32));
        assertArrayEquals("banned", new long[]{21L}, of(send, two));
        stub.visible = true;
        assertArrayEquals("held Visible", two, of(send, two));
        stub.visible = false;
        stub.privateGroup = false;
        assertArrayEquals("a public group", two, of(send, two));
        assertEquals(1, stub.ruleReads);
        assertEquals(2, stub.seenReads);
        assertEquals("nothing read in a group held Visible or a public one", 8, stub.banReads);
        final int read = stub.weighed;
        stub.privateGroup = true;
        stub.visible = true;
        assertArrayEquals(two, of(ownSend(ours(ts)), two));
        stub.privateGroup = false;
        assertArrayEquals(two, of(ownSend(ours(ts)), two));
        assertEquals("a new send in a group held Visible or a public one", read, stub.weighed);
    }

    /** KHANDAQ (GRP-28, section 12 rule 7): a first sight that cannot be read sends nothing, and is read again. */
    @Test
    public void a_first_sight_that_cannot_be_read_sends_nothing_and_is_read_again() throws Exception
    {
        final long ts = System.currentTimeMillis() / 1000L - 3_600L;
        final long[] one = {21L};
        stub.reset();
        stub.privateGroup = true;
        stub.ruleSince = ts - 7L * GroupFileHolderServe.DAY_SECONDS;
        member(21L, "B1", (ts - 3_600L) * 1000L);
        stub.unreadable.add("B1".repeat(32));
        final Object send = ownSend(ours(ts));
        assertArrayEquals("not read", new long[0], of(send, one));
        assertArrayEquals("read again", one, of(send, one));
        assertArrayEquals(one, of(send, one));
        assertEquals("kept once it was read", 2, stub.seenReads);
    }

    /**
     * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7): a member removed there or banned while
     * a send of ours goes (GroupFileHolderServe.memberExcluded: toxcore's kick, our removal, a ban that came to
     * hold) gets nothing more of it, from its next packet to its end, nor its wake, also while its first sight reads
     * as before: back in the group, or its ban lifted. The group's id and the key in either case. A send that begins
     * later reads its first sight again; held Visible, where the rule does not decide, the send goes to each member.
     */
    @Test
    public void a_member_removed_or_banned_while_our_send_goes_gets_nothing_more_of_it() throws Exception
    {
        final long ts = System.currentTimeMillis() / 1000L - 3_600L;
        final long[] two = {21L, 22L};
        stub.reset();
        stub.privateGroup = true;
        stub.ruleSince = ts - 7L * GroupFileHolderServe.DAY_SECONDS;
        member(21L, "B1", (ts - 3_600L) * 1000L);
        member(22L, "B2", (ts - 60L) * 1000L);
        final Object send = ownSend(ours(ts));
        assertArrayEquals(two, of(send, two));
        GroupFileHolderServe.memberExcluded(GROUP, "B1".repeat(32));
        assertArrayEquals("from its next packet", new long[]{22L}, of(send, two));
        assertFalse("nor its wake", admits(send, "B1".repeat(32)));
        assertTrue(admits(send, "B2".repeat(32)));
        assertArrayEquals("to its end", new long[]{22L}, of(send, two));
        GroupFileHolderServe.memberExcluded(GROUP.toUpperCase(Locale.ROOT), "b2".repeat(32));
        assertArrayEquals("the group's id and the key in either case", new long[0], of(send, two));
        assertArrayEquals("a send that begins later", two, of(ownSend(ours(ts)), two));
        stub.visible = true;
        assertArrayEquals("held Visible", two, of(send, two));
    }

    /**
     * KHANDAQ (GRP-28, section 12 rule 7): what counts for a send of ours is a removal or a ban while it goes, of a
     * member of its group: one before it began, one in another group, of another member, or with no group or key
     * changes nothing for it.
     */
    @Test
    public void a_removal_before_our_send_began_in_another_group_or_of_another_member_changes_nothing()
            throws Exception
    {
        final long ts = System.currentTimeMillis() / 1000L - 3_600L;
        final long[] two = {21L, 22L};
        stub.reset();
        stub.privateGroup = true;
        stub.ruleSince = ts - 7L * GroupFileHolderServe.DAY_SECONDS;
        member(21L, "B1", (ts - 3_600L) * 1000L);
        member(22L, "B2", (ts - 60L) * 1000L);
        GroupFileHolderServe.memberExcluded(GROUP, "B1".repeat(32));
        final Object send = ownSend(ours(ts));
        GroupFileHolderServe.memberExcluded("ab".repeat(32), "B2".repeat(32));
        GroupFileHolderServe.memberExcluded(GROUP, "B3".repeat(32));
        GroupFileHolderServe.memberExcluded(null, "B2".repeat(32));
        GroupFileHolderServe.memberExcluded(GROUP, null);
        assertArrayEquals(two, of(send, two));
        assertTrue(admits(send, "B1".repeat(32)));
        assertTrue(admits(send, "B2".repeat(32)));
    }

    /**
     * KHANDAQ (GRP-28, section 12 rule 7): whether the rule holds for the file of one send of ours (OwnSend.holds): in
     * a group whose privacy reads as private and whose history for new members this device does not hold Visible, for
     * a file newer than the time this device first ran with that condition, which is read once in a send; and when
     * what it reads cannot be read.
     */
    @Test
    public void rule_7_holds_for_a_file_of_ours_newer_than_the_rule_in_a_private_group_not_held_visible()
            throws Exception
    {
        final long ts = System.currentTimeMillis() / 1000L - 3_600L;
        stub.reset();
        stub.privateGroup = true;
        stub.ruleSince = ts - 1L;
        final Object send = ownSend(ours(ts));
        assertTrue("a file newer than the rule", holds(send));
        assertTrue(holds(send));
        assertEquals("the time of the rule, once in a send", 1, stub.ruleReads);
        stub.ruleSince = ts;
        assertFalse("a file of the second of the rule", holds(ownSend(ours(ts))));
        stub.ruleSince = ts + 60L;
        assertFalse("a file older than the rule", holds(ownSend(ours(ts))));
        stub.ruleSince = ts - 1L;
        stub.visible = true;
        assertFalse("held Visible", holds(ownSend(ours(ts))));
        stub.visible = false;
        stub.privateGroup = false;
        assertFalse("a public group", holds(ownSend(ours(ts))));
        stub.privateGroup = true;
        stub.broken = true;
        assertTrue("what it reads cannot be read", holds(ownSend(ours(ts))));
    }

    /**
     * KHANDAQ (GRP-28, section 12 rule 7): the wake of a file of ours that the rule holds for goes only to the contacts
     * of the members its send goes to, online or not (OwnSend.admits, by the member's key): first seen in the group
     * before the file, and not banned; never for no key.
     */
    @Test
    public void the_wake_of_our_file_under_rule_7_goes_to_a_member_first_seen_before_it_and_not_banned()
            throws Exception
    {
        final long ts = System.currentTimeMillis() / 1000L - 3_600L;
        weighsMembers(true, false, ts - 7L * GroupFileHolderServe.DAY_SECONDS, ts);
        final Object send = ownSend(ours(ts));
        assertTrue("first seen an hour before it", admits(send, "B1".repeat(32)));
        assertTrue("a millisecond before its second", admits(send, "B8".repeat(32)));
        assertFalse("never seen", admits(send, "B2".repeat(32)));
        assertFalse("in its second", admits(send, "B3".repeat(32)));
        assertFalse("a minute after it", admits(send, "B5".repeat(32)));
        assertFalse("banned", admits(send, "B6".repeat(32)));
        assertFalse("no key", admits(send, null));
    }

    /**
     * KHANDAQ (GRP-28, section 12 rule 7): outside the rule the wake of a file of ours goes to the contacts of every
     * member, as before: in a group held Visible, in a public one, for a file of the second of the rule or older.
     */
    @Test
    public void outside_rule_7_the_wake_of_our_file_goes_to_every_member() throws Exception
    {
        final long ts = System.currentTimeMillis() / 1000L - 3_600L;
        final long rule = ts - 7L * GroupFileHolderServe.DAY_SECONDS;
        final String[] members = {"B1".repeat(32), "B2".repeat(32), "B5".repeat(32), "B6".repeat(32)};
        for (final String member : members)
        {
            weighsMembers(true, true, rule, ts);
            assertTrue("held Visible", admits(ownSend(ours(ts)), member));
            weighsMembers(false, false, rule, ts);
            assertTrue("a public group", admits(ownSend(ours(ts)), member));
            weighsMembers(true, false, ts, ts);
            assertTrue("a file of the second of the rule", admits(ownSend(ours(ts)), member));
            weighsMembers(true, false, ts + 60L, ts);
            assertTrue("a file older than the rule", admits(ownSend(ours(ts)), member));
        }
    }

    /**
     * KHANDAQ (GRP-28, section 12 rule 7): under the rule a member whose first sight cannot be read gets no wake of a
     * file of ours, and its first sight is read again at the next; nor does any member while the group's privacy cannot
     * be read.
     */
    @Test
    public void a_member_whose_facts_cannot_be_read_gets_no_wake_under_rule_7() throws Exception
    {
        final long ts = System.currentTimeMillis() / 1000L - 3_600L;
        weighsMembers(true, false, ts - 7L * GroupFileHolderServe.DAY_SECONDS, ts);
        stub.unreadable.add("B1".repeat(32));
        final Object send = ownSend(ours(ts));
        assertFalse("its first sight not read", admits(send, "B1".repeat(32)));
        assertTrue("read again", admits(send, "B1".repeat(32)));
        stub.broken = true;
        assertFalse("the privacy of the group not read", admits(send, "B1".repeat(32)));
    }

    /**
     * KHANDAQ (GRP-28, section 12 rule 7): the time this device first ran with the condition of rule 7 in a private
     * group is kept once in the profile's rows, in Unix seconds, under the key iOS keeps it under: written when none is
     * kept; 0 without a profile.
     */
    @Test
    public void the_time_it_first_ran_with_the_rule_of_a_private_group_is_kept_once_in_the_profile() throws Exception
    {
        final String key = "kqgroupfile_private_rule_since";
        final Map<String, String> kept = new HashMap<>();
        final boolean[] open = {true};
        final GroupMessageTombstones.Rows rows = new GroupMessageTombstones.Rows()
        {
            @Override
            public boolean ready()
            {
                return open[0];
            }

            @Override
            public String get(final String k)
            {
                return kept.get(k);
            }

            @Override
            public void put(final String k, final String value)
            {
                kept.put(k, value);
            }

            @Override
            public void remove(final String k)
            {
                kept.remove(k);
            }
        };
        assertEquals(1_766_000_000L, ruleSince(rows, 1_766_000_000L));
        assertEquals(Collections.singletonMap(key, "1766000000"), kept);
        assertEquals(1_766_000_000L, ruleSince(rows, 1_766_000_500L));
        assertEquals("1766000000", kept.get(key));
        // Nothing kept reads as a time: written again.
        kept.put(key, "0");
        assertEquals(1_766_001_000L, ruleSince(rows, 1_766_001_000L));
        kept.put(key, "soon");
        assertEquals(1_766_002_000L, ruleSince(rows, 1_766_002_000L));
        assertEquals("1766002000", kept.get(key));
        // Without a profile: 0, and nothing written.
        open[0] = false;
        kept.clear();
        assertEquals(0L, ruleSince(rows, 1_766_003_000L));
        assertTrue(kept.isEmpty());
    }

    @Test
    public void the_rule_of_a_private_group_is_wired_where_requests_come_and_where_tox_starts()
    {
        // A REQUEST of a file of ours, 01 14 or 02 14: weighed after its version, before a member that stopped the file
        // takes it up again.
        assertInOrder(bare(body(read(JAVA + "NgcGroupFileTransfer.java"), "static void handleIncomingFileRequest(")),
                      "if(data[6]!=versionOf(outgoing.filesize)){",
                      "if(!GroupFileHolderServe.authorServes(groupNumber,peerId,groupId,outgoing)){",
                      "askedAgain(groupNumber,groupId,msgIdHex,peerId);");
        // The time it first ran with the rule: kept as a profile's Tox starts.
        assertTrue(bare(body(read(JAVA + "TrifaToxService.java"), "void tox_thread_start_fg()")).contains(
                "GroupFileHolderServe.keepPrivateRuleSince();"));
        // What the app reads to weigh it.
        final String holder = bare(read(JAVA + "GroupFileHolderServe.java"));
        for (final String part : new String[]{
                "publicbooleanprivateGroup(finallonggroupNumber){returnNgcHistoryPrivacy.isPrivate(groupNumber);}",
                "returnNewMemberHistorySetting.isVisible(context,groupId);",
                "finalGroupPeerDBrow=HelperGroup.lookup_group_peer_by_pubkey(groupId,memberKey);"
                + "return(row==null)?0L:row.first_join_timestamp;",
                "publicbooleanbanned(finalStringgroupId,finalStringmemberKey){"
                + "returnGroupModeration.banned(groupId,memberKey);}",
                "publiclongprivateRuleSince(){returnkeepPrivateRuleSince();}",
                "returnprivateRuleSince(HelperMessageDelete.G_OPTS_ROWS,System.currentTimeMillis()/1000L);"})
        {
            assertTrue(part, holder.contains(part));
        }
    }

    @Test
    public void a_request_for_a_file_of_its_own_is_answered_as_its_01_14()
    {
        stub.row = ours();
        final byte[] asked = GroupFileHolderRequest.packet(FILE_ID, new int[]{1, 2});
        ask(ASKER_PEER, asked);
        assertEquals(1, stub.asAuthor.size());
        final byte[] request = stub.asAuthor.get(0);
        assertEquals(asked.length, request.length);
        assertEquals(NgcGroupFileTransfer.VERSION_V1, request[6]);
        assertEquals(NgcGroupFileTransfer.PKT_FILE_REQUEST, request[7]);
        assertArrayEquals(Arrays.copyOfRange(asked, 8, asked.length), Arrays.copyOfRange(request, 8, request.length));
        ask(ASKER_PEER, GroupFileHolderRequest.packet(FILE_ID, new int[0]));
        assertEquals(2, stub.asAuthor.size());
        assertEquals(44, stub.asAuthor.get(1).length);
        // One the author cannot read is dropped as a holder drops it, before the author sees it.
        ask(ASKER_PEER, listed(3, new int[]{0, 1}));
        assertEquals(2, stub.asAuthor.size());
        assertTrue(stub.served.isEmpty());
    }

    @Test
    public void a_holder_serves_one_members_file_at_a_time_and_the_whole_file_twice_a_day()
    {
        GroupFileHolderServe.checked(stub.row);
        ask(ASKER_PEER, GroupFileHolderRequest.packet(FILE_ID, new int[0]));
        assertEquals(Collections.singletonList("11 whole"), stub.served);
        // Another member waits while it goes.
        ask(OTHER_PEER, GroupFileHolderRequest.packet(FILE_ID, new int[0]));
        assertEquals(1, stub.served.size());
        // The member it goes to: the chunks it asks for join it, the whole file goes already.
        ask(ASKER_PEER, GroupFileHolderRequest.packet(FILE_ID, new int[]{5, 2, 99}));
        assertEquals(Arrays.asList("11 whole", "11 2,5"), stub.served);
        ask(ASKER_PEER, GroupFileHolderRequest.packet(FILE_ID, new int[0]));
        assertEquals(2, stub.served.size());

        stub.running.clear();
        // Chunks only to a member it sent the file whole.
        ask(OTHER_PEER, GroupFileHolderRequest.packet(FILE_ID, new int[]{1}));
        assertEquals(2, stub.served.size());
        ask(ASKER_PEER, GroupFileHolderRequest.packet(FILE_ID, new int[]{3}));
        assertEquals("11 3", stub.served.get(2));
        stub.running.clear();
        ask(ASKER_PEER, GroupFileHolderRequest.packet(FILE_ID, new int[0]));
        assertEquals("11 whole", stub.served.get(3));
        stub.running.clear();
        // Not a third time that day; another member counts its own.
        ask(ASKER_PEER, GroupFileHolderRequest.packet(FILE_ID, new int[0]));
        assertEquals(4, stub.served.size());
        ask(OTHER_PEER, GroupFileHolderRequest.packet(FILE_ID, new int[0]));
        assertEquals("12 whole", stub.served.get(4));
        stub.running.clear();

        // Nobody's request goes from ourselves, nor one for a file it has no row of, nor one it cannot read.
        ask(SELF_PEER, GroupFileHolderRequest.packet(FILE_ID, new int[0]));
        final byte[] another = Arrays.copyOf(FILE_ID, FILE_ID.length);
        another[5] ^= 0x01;
        ask(OTHER_PEER, GroupFileHolderRequest.packet(another, new int[0]));
        ask(OTHER_PEER, GroupFileHolderRequest.packet(FILE_ID, new int[]{40}));
        final byte[] whole = GroupFileHolderRequest.packet(FILE_ID, new int[0]);
        GroupFileHolderServe.onPacket(GROUP_NUMBER, OTHER_PEER, whole, whole.length + 1L);
        assertEquals(5, stub.served.size());
        assertTrue(stub.asAuthor.isEmpty());
    }

    @Test
    public void bytes_this_run_did_not_hash_are_hashed_once_before_they_go()
    {
        ask(ASKER_PEER, GroupFileHolderRequest.packet(FILE_ID, new int[0]));
        assertEquals(1, stub.hashing.size());
        assertTrue(stub.served.isEmpty());
        // One hash of the file at a time, whoever asks meanwhile.
        ask(OTHER_PEER, GroupFileHolderRequest.packet(FILE_ID, new int[0]));
        assertEquals(1, stub.hashing.size());
        stub.hashing.get(0).done(true);
        assertEquals(Collections.singletonList("11 whole"), stub.served);
        stub.running.clear();
        // Checked: the next one goes at once.
        ask(OTHER_PEER, GroupFileHolderRequest.packet(FILE_ID, new int[0]));
        assertEquals(Arrays.asList("11 whole", "12 whole"), stub.served);
        assertEquals(1, stub.hashing.size());
    }

    @Test
    public void bytes_with_another_hash_never_go_and_the_file_is_not_hashed_again()
    {
        ask(ASKER_PEER, GroupFileHolderRequest.packet(FILE_ID, new int[0]));
        assertTrue(GroupFileHolderServe.holds(stub.row, System.currentTimeMillis()));
        stub.hashing.get(0).done(false);
        assertTrue(stub.served.isEmpty());
        ask(ASKER_PEER, GroupFileHolderRequest.packet(FILE_ID, new int[0]));
        assertEquals(1, stub.hashing.size());
        assertTrue(stub.served.isEmpty());
        assertFalse(GroupFileHolderServe.holds(stub.row, System.currentTimeMillis()));
    }

    @Test
    public void a_hash_that_could_not_start_or_a_member_gone_meanwhile_sends_nothing()
    {
        stub.hashStarts = false;
        ask(ASKER_PEER, GroupFileHolderRequest.packet(FILE_ID, new int[0]));
        assertTrue(stub.hashing.isEmpty());
        stub.hashStarts = true;
        ask(ASKER_PEER, GroupFileHolderRequest.packet(FILE_ID, new int[0]));
        assertEquals(1, stub.hashing.size());
        // The peer number is another member's by the time the file is hashed.
        stub.gone.add(ASKER_PEER);
        stub.hashing.get(0).done(true);
        assertTrue(stub.served.isEmpty());
        stub.gone.clear();
        ask(ASKER_PEER, GroupFileHolderRequest.packet(FILE_ID, new int[0]));
        assertEquals(Collections.singletonList("11 whole"), stub.served);
    }

    @Test
    public void nothing_that_rule_7_keeps_from_going_goes_nor_says_it_holds_the_file()
    {
        final long now = System.currentTimeMillis();
        assertTrue(GroupFileHolderServe.holds(stub.row, now));
        final GroupMessage base = stub.row;

        assertKept("private", () -> stub.row.private_message = 1);
        assertKept("sent privately", () -> stub.row.sent_privately_to_tox_group_peer_pubkey = ASKER);
        assertKept("restored", () -> {
            stub.row.was_synced = true;
            stub.row.tox_group_peer_pubkey_syncer_01 = null;
        });
        assertKept("a day old", () -> stub.row.file_sig_ts = now / 1000L - GroupFileHolderServe.DAY_SECONDS);
        assertKept("no signature", () -> stub.row.file_sig = null);
        assertKept("deleted", () -> stub.deleted = true);
        assertKept("ending by auto-delete", () -> stub.ends = true);
        assertKept("not taken by itself", () -> stub.takes = false);
        assertKept("not whole", () -> stub.whole = false);
        assertKept("no signed name", () -> stub.name = null);
        assertKept("its tail not kept", () -> stub.tail = null);
        assertKept("of v2", () -> stub.row.filesize = 200L * 1024L * 1024L + 1L);

        // A row of the history that its relayer named is no restored one.
        stub.row = base;
        stub.row.was_synced = true;
        stub.row.tox_group_peer_pubkey_syncer_01 = OTHER;
        assertTrue(GroupFileHolderServe.holds(stub.row, now));
        GroupFileHolderServe.checked(stub.row);
        ask(ASKER_PEER, GroupFileHolderRequest.packet(FILE_ID, new int[0]));
        assertEquals(Collections.singletonList("11 whole"), stub.served);
        // Ours says it holds its file by the rule of the author (GroupFileRecordServer), not by this one.
        assertFalse(GroupFileHolderServe.holds(ours(), now));
    }

    @Test
    public void a_row_a_backup_restored_is_one_synced_from_no_member()
    {
        final GroupMessage m = new GroupMessage();
        assertFalse(GroupFileHolderServe.restored(m));
        m.was_synced = true;
        assertTrue(GroupFileHolderServe.restored(m));
        m.tox_group_peer_pubkey_syncer_01 = "";
        assertTrue(GroupFileHolderServe.restored(m));
        m.tox_group_peer_pubkey_syncer_01 = OTHER;
        assertFalse(GroupFileHolderServe.restored(m));
    }

    @Test
    public void the_begin_a_holder_sends_is_the_one_its_author_sent()
    {
        final int chunks = GroupFileHolderServe.chunksOf(SIZE);
        assertEquals(11, chunks);
        stub.row.file_sig_ts = FILE_TS;
        final byte[] begin = NgcGroupFileTransfer.beginPacketFor(stub.row, FILE_ID, SIZE, chunks,
                                                                 NgcGroupFileTransfer.VERSION_V1, null, true);
        assertNotNull(begin);
        final GroupFileSignature.Offer offer = GroupFileSignature.ofBegin(begin, begin.length);
        assertNotNull(offer);
        assertArrayEquals(FILE_ID, offer.fileId);
        assertEquals(FILE_TS, offer.created);
        assertEquals(SIZE, offer.size);
        assertArrayEquals(NAME, offer.name);
        assertArrayEquals(PHOTO_TAIL, offer.tail);

        // Byte for byte the BEGIN of the author's own send of a file without a tail, under that name and time.
        stub.tail = new byte[0];
        stub.name = utf8("notes.pdf");
        final GroupMessage own = ours();
        own.file_name = "notes.pdf";
        own.sent_timestamp = FILE_TS * 1000L + 731L;
        assertArrayEquals(NgcGroupFileTransfer.beginPacketFor(own, FILE_ID, SIZE, chunks,
                                                              NgcGroupFileTransfer.VERSION_V1, null, true),
                          NgcGroupFileTransfer.beginPacketFor(stub.row, FILE_ID, SIZE, chunks,
                                                              NgcGroupFileTransfer.VERSION_V1, null, true));

        // The bytes the signature covers, those of no UTF-8 too.
        stub.name = new byte[]{(byte) 0xff, 0x41, 0x20};
        final byte[] raw = NgcGroupFileTransfer.beginPacketFor(stub.row, FILE_ID, SIZE, chunks,
                                                               NgcGroupFileTransfer.VERSION_V1, null, true);
        assertNotNull(raw);
        assertArrayEquals(stub.name, GroupFileSignature.ofBegin(raw, raw.length).name);

        // None when it cannot be given back: no signed name, no kept tail, a time a BEGIN cannot carry, another size.
        stub.name = null;
        assertNull(NgcGroupFileTransfer.beginPacketFor(stub.row, FILE_ID, SIZE, chunks,
                                                       NgcGroupFileTransfer.VERSION_V1, null, true));
        stub.name = NAME;
        stub.tail = null;
        assertNull(NgcGroupFileTransfer.beginPacketFor(stub.row, FILE_ID, SIZE, chunks,
                                                       NgcGroupFileTransfer.VERSION_V1, null, true));
        stub.tail = PHOTO_TAIL;
        stub.row.file_sig_ts = 0x1_0000_0000L;
        assertNull(NgcGroupFileTransfer.beginPacketFor(stub.row, FILE_ID, SIZE, chunks,
                                                       NgcGroupFileTransfer.VERSION_V1, null, true));
        stub.row.file_sig_ts = FILE_TS;
        assertNull(NgcGroupFileTransfer.beginPacketFor(stub.row, FILE_ID, SIZE + 1L, chunks,
                                                       NgcGroupFileTransfer.VERSION_V1, null, true));
        // Never an offer of v2 for another member's file.
        stub.row.filesize = 200L * 1024L * 1024L + 1L;
        assertNull(NgcGroupFileTransfer.beginPacketFor(stub.row, FILE_ID, stub.row.filesize,
                                                       GroupFileHolderServe.chunksOf(stub.row.filesize),
                                                       NgcGroupFileTransfer.VERSION_V2, null, true));
    }

    @Test
    public void bytes_whose_signature_checked_in_this_run_go_without_a_second_hash()
    {
        final List<GroupMessage> kept = new ArrayList<>();
        final boolean[] good = {true};
        stub.row.filename_fullpath = "/vfs/files/" + GROUP + "/photo.jpg";
        GroupFileSignature.useForTest(new GroupFileSignature.Rows()
        {
            @Override
            public List<GroupMessage> theirFiles(final String groupId, final String senderKey,
                                                 final String fileIdHex)
            {
                return Collections.singletonList(stub.row);
            }

            @Override
            public void keep(final GroupMessage row, final long ts, final String sha256Hex, final String sigHex,
                             final String tailSha256Hex)
            {
                kept.add(row);
                row.file_sig_ts = ts;
                row.file_sha256 = sha256Hex;
                row.file_sig = sigHex;
                row.file_tail_sha256 = tailSha256Hex;
            }

            @Override
            public String completePath(final GroupMessage row)
            {
                return row.filename_fullpath;
            }
        }, null, new GroupFileSignature.Files()
        {
            @Override
            public byte[] sha256OfOurs(final GroupMessage g)
            {
                return null;
            }

            @Override
            public boolean hasHash(final String path, final byte[] expected)
            {
                return good[0];
            }
        }, Runnable::run);
        GroupFileSignature.afterComplete(GROUP, FILE_HEX, stub.row.filename_fullpath);
        ask(ASKER_PEER, GroupFileHolderRequest.packet(FILE_ID, new int[0]));
        assertTrue(stub.hashing.isEmpty());
        assertEquals(Collections.singletonList("11 whole"), stub.served);

        // Bytes with another hash lose the signature: nothing goes and nothing is hashed for them.
        GroupFileHolderServe.useForTest(stub);
        good[0] = false;
        GroupFileSignature.afterComplete(GROUP, FILE_HEX, stub.row.filename_fullpath);
        assertEquals(1, kept.size());
        assertNull(stub.row.file_sig);
        stub.running.clear();
        ask(OTHER_PEER, GroupFileHolderRequest.packet(FILE_ID, new int[0]));
        assertTrue(stub.hashing.isEmpty());
        assertEquals(1, stub.served.size());

        // KHANDAQ (task 41, section 12 rule 6): bytes that came from a source with the signed hash are checked as well.
        stub.row = theirs(System.currentTimeMillis() / 1000L - 3600L);
        GroupFileHolderServe.useForTest(stub);
        GroupFileHolderServe.checked(GROUP, FILE_HEX, NgcHskStore.fromHex(stub.row.file_sha256));
        stub.running.clear();
        ask(OTHER_PEER, GroupFileHolderRequest.packet(FILE_ID, new int[0]));
        assertTrue(stub.hashing.isEmpty());
        assertEquals(Arrays.asList("11 whole", "12 whole"), stub.served);
    }

    /**
     * KHANDAQ (GRP-28, section 12 rule 4): the records of a file of ours say that this device holds it (bit 1) only
     * while all its bytes are here, where its 01 14 reads them (the holder's Device.whole), and its send was not taken
     * back (HelperGroup.is_ngc_send_cancelled, which reads the database).
     */
    @Test
    public void a_record_of_a_file_of_ours_says_it_holds_it_only_while_it_is_here_whole()
    {
        final OrmaDatabase before = TrifaToxService.orma;
        TrifaToxService.orma = new InMemoryOrma();
        try
        {
            final GroupMessage mine = ours();
            // An id no other test asks about: what the database said of its send is kept for the run.
            mine.msg_id_hash = "5C".repeat(31) + "28";
            stub.whole = true;
            assertTrue(GroupFileRecordServer.APP.holds(mine));
            stub.whole = false;
            assertFalse(GroupFileRecordServer.APP.holds(mine));
        }
        finally
        {
            TrifaToxService.orma = before;
        }
    }

    /**
     * KHANDAQ (GRP-28, section 12 rule 7): a 01 14 is answered only for a file of ours, the row of our key; one for
     * another member's file gets nothing, as such a file goes only on a 02 54, under rule 7.
     */
    @Test
    public void a_01_14_is_answered_only_for_a_file_of_ours()
    {
        final String request = bare(body(read(JAVA + "NgcGroupFileTransfer.java"),
                                         "static void handleIncomingFileRequest("));
        assertInOrder(request,
                      "finalGroupMessageoutgoing=HelperGroup.find_group_message_by_msg_id_hash(groupId,msgIdHex);",
                      "if(outgoing==null||outgoing.direction!=1){return;}",
                      "if(outgoing.tox_group_peer_pubkey==null||!selfPubkey.equalsIgnoreCase("
                      + "outgoing.tox_group_peer_pubkey)){return;}",
                      "if(HelperGroup.is_ngc_send_cancelled(groupId,msgIdHex)){",
                      "sendGroupFileChunkedSelective(outgoing,peerId,wanted);",
                      "sendGroupFileChunked(outgoing,peerId);");
        assertEquals(1, count(request, "sendGroupFileChunkedSelective("));
        assertEquals(1, count(request, "sendGroupFileChunked("));
    }

    @Test
    public void it_is_wired_where_requests_come_and_files_go()
    {
        final String main = read(JAVA + "MainActivity.java");
        // To us alone: after the mute of a member, with the history's packets, before the transfer of files.
        assertInOrder(bare(body(main, "static void android_tox_callback_group_custom_private_packet_cb_method(")),
                      "if(is_group_muted_or_kicked_peer(group_number,peer_id))",
                      "if(GroupFileRecord.isFileRecord(data,length)){GroupFileRecordClient.onPacket(group_number,"
                      + "peer_id,data,length);return;}",
                      "if(GroupFileHolderRequest.isHolderRequest(data,length)){GroupFileHolderServe.onPacket("
                      + "group_number,peer_id,data,length);return;}",
                      "if(routeNgcChunkedFileTransferPacket(group_number,peer_id,data,length))");
        // To the whole group: dropped.
        final String group = bare(body(main, "static void android_tox_callback_group_custom_packet_cb_method("));
        assertInOrder(group, "if(GroupFileHolderRequest.isHolderRequest(data,length)){return;}",
                      "if(routeNgcChunkedFileTransferPacket(group_number,peer_id,data,length))");
        assertFalse(group.contains("GroupFileHolderServe"));
        assertEquals(1, count(main, "GroupFileHolderServe.onPacket("));

        // Its BEGIN, then its chunks, as a file of ours goes on a member's request.
        final String transfer = read(JAVA + "NgcGroupFileTransfer.java");
        assertInOrder(bare(body(transfer, "static byte[] beginPacketFor(")),
                      "if((version==0)||(version!=versionOf(fileSize))){returnnull;}",
                      "if(g.direction!=1){return(version==VERSION_V1)?GroupFileHolderServe.beginOf(g,msgId,fileSize,"
                      + "totalChunks):null;}",
                      "if(version==VERSION_V1){returnwithTail(buildBeginPacket(msgId,g.file_name,");
        // KHANDAQ (MED-16): a member that stopped it and asks for it again takes it up again (askedAgain).
        assertEquals("{if(g!=null&&g.direction!=1&&peerId>=0L){askedAgain(g,peerId);"
                     + "enqueueChunkedSend(g,peerId,wanted);}}",
                     bare(body(transfer, "static void serveTheirFile(")));
        assertTrue(bare(body(transfer, "static boolean servesTo(")).contains(
                "returninflightServes.contains(key)||SERVES.has(key+\":\"+peerId);"));
        final String holder = read(JAVA + "GroupFileHolderServe.java");
        assertTrue(bare(holder).contains("NgcGroupFileTransfer.serveTheirFile(row,peerId,wanted);"));
        assertTrue(bare(holder).contains("returnNgcGroupFileTransfer.servesTo(row,peerId);"));
        // A row that ends by auto-delete within 60 s goes no more than the history serves it (AUTO-DELETE.md 8.1).
        assertTrue(bare(holder).contains("publicbooleanends(finalGroupMessagerow){"
                                         + "return!AutoDeleteGroup.serves(row);}"));
        // A file whose bytes had its signed hash in this run is marked, and the bit 1 of its record asks the rule.
        assertTrue(bare(body(read(JAVA + "GroupFileSignature.java"), "private static void check(")).contains(
                "else{GroupFileHolderServe.checked(row);}"));
        assertTrue(bare(read(JAVA + "GroupFileRecordServer.java")).contains(
                "if(gm.direction!=1){returnGroupFileHolderServe.holds(gm,System.currentTimeMillis());}"));
    }

    // =============================================================================================

    private void ask(final long peerId, final byte[] packet)
    {
        assertNotNull(packet);
        GroupFileHolderServe.onPacket(GROUP_NUMBER, peerId, packet, packet.length);
    }

    /**
     * KHANDAQ (GRP-28, rule 7): what this device weighs in a group of that privacy, of the member of ASKER_PEER: first
     * seen there at {@code firstSeenMs} (0: never), banned or not; and when it first ran with the condition of a
     * private group, {@code ruleSince}.
     */
    private void weighs(final boolean privateGroup, final boolean visible, final long firstSeenMs,
                        final boolean banned, final long ruleSince)
    {
        stub.privateGroup = privateGroup;
        stub.visible = visible;
        if (firstSeenMs > 0L)
        {
            stub.firstSeen.put(ASKER, firstSeenMs);
        }
        if (banned)
        {
            stub.banned.add(ASKER);
        }
        stub.ruleSince = ruleSince;
    }

    /**
     * The member of ASKER_PEER asks the holder of {@code row}, or its author, for the whole file, rule 7 weighing as
     * {@link #weighs} says: "whole", "author" or "none". Bytes of a member's file had the signed hash in this run.
     */
    private String askedIn(final GroupMessage row, final boolean privateGroup, final boolean visible,
                           final long firstSeenMs, final boolean banned, final long ruleSince)
    {
        GroupFileHolderServe.useForTest(stub);
        stub.reset();
        stub.row = row;
        weighs(privateGroup, visible, firstSeenMs, banned, ruleSince);
        if (row.direction != 1)
        {
            GroupFileHolderServe.checked(row);
        }
        ask(ASKER_PEER, GroupFileHolderRequest.packet(FILE_ID, new int[0]));
        return !stub.asAuthor.isEmpty() ? "author" : (!stub.served.isEmpty() ? "whole" : "none");
    }

    /**
     * A 02 54 for the whole file as a holder-serve case of rule 7 writes it (ngc_histsync_vectors.serve_case): of
     * another member's file an hour old by its signed ts, signed, with the signed hash, that nothing keeps from going,
     * unless it is ours; in a private group whose history for new members this device does not hold Visible, of a
     * member first seen there an hour before the file and not banned, a file signed a week after this device first ran
     * with that condition, unless it says.
     */
    private final class Weighed
    {
        private boolean own;
        private boolean privateGroup = true;
        private boolean visible;
        private Long seenBefore = 3_600L;
        private boolean banned;
        private long ruleBefore = 7L * GroupFileHolderServe.DAY_SECONDS;

        Weighed own()
        {
            own = true;
            return this;
        }

        Weighed inPublic()
        {
            privateGroup = false;
            return this;
        }

        Weighed visible()
        {
            visible = true;
            return this;
        }

        /** null: never seen, or forgotten at a removal or a ban. */
        Weighed seenBefore(final Long seconds)
        {
            seenBefore = seconds;
            return this;
        }

        Weighed banned()
        {
            banned = true;
            return this;
        }

        Weighed ruleBefore(final long seconds)
        {
            ruleBefore = seconds;
            return this;
        }

        String answer()
        {
            final long ts = System.currentTimeMillis() / 1000L - 3_600L;
            return askedIn(own ? ours(ts) : theirs(ts), privateGroup, visible,
                           (seenBefore == null) ? 0L : (ts - seenBefore) * 1000L, banned, ts - ruleBefore);
        }
    }

    /** GroupFileHolderServe.authorServes of a REQUEST of the member of ASKER_PEER, rule 7 weighing as said. */
    private boolean authorServes(final GroupMessage row, final boolean privateGroup, final boolean visible,
                                 final long firstSeenMs, final boolean banned, final long ruleSince) throws Exception
    {
        stub.reset();
        weighs(privateGroup, visible, firstSeenMs, banned, ruleSince);
        final Method authorServes;
        try
        {
            authorServes = GroupFileHolderServe.class.getDeclaredMethod("authorServes", long.class, long.class,
                                                                        String.class, GroupMessage.class);
        }
        catch (NoSuchMethodException e)
        {
            throw new AssertionError("no GroupFileHolderServe.authorServes", e);
        }
        authorServes.setAccessible(true);
        return (Boolean) invoke(authorServes, GROUP_NUMBER, ASKER_PEER, GROUP, row);
    }

    /**
     * The members of peers 21 to 28 for a file of {@code ts}, in a group whose privacy reads as said, held Visible or
     * not, where this device first ran with the rule at {@code ruleSince}: first seen there an hour before the file
     * (21), never (22), in its second (23 and 24), a minute after it (25), an hour before it and banned (26), with a
     * key that cannot be read (27), a millisecond before its second (28).
     */
    private void weighsMembers(final boolean privateGroup, final boolean visible, final long ruleSince, final long ts)
    {
        stub.reset();
        stub.privateGroup = privateGroup;
        stub.visible = visible;
        stub.ruleSince = ruleSince;
        member(21L, "B1", (ts - 3_600L) * 1000L);
        member(22L, "B2", 0L);
        member(23L, "B3", ts * 1000L);
        member(24L, "B4", ts * 1000L + 999L);
        member(25L, "B5", (ts + 60L) * 1000L);
        member(26L, "B6", (ts - 3_600L) * 1000L);
        stub.banned.add("B6".repeat(32));
        stub.keys.put(27L, null);
        member(28L, "B8", ts * 1000L - 1L);
    }

    /** The member of {@code peerId}, its key {@code hexByte} 32 times, first seen at {@code firstSeenMs}, 0: never. */
    private void member(final long peerId, final String hexByte, final long firstSeenMs)
    {
        final String key = hexByte.repeat(32);
        stub.keys.put(peerId, key);
        if (firstSeenMs > 0L)
        {
            stub.firstSeen.put(key, firstSeenMs);
        }
    }

    /** GroupFileHolderServe.ownSend of the row: one send of our file. */
    private static Object ownSend(final GroupMessage row) throws Exception
    {
        final Method ownSend;
        try
        {
            ownSend = GroupFileHolderServe.class.getDeclaredMethod("ownSend", GroupMessage.class);
        }
        catch (NoSuchMethodException e)
        {
            throw new AssertionError("no GroupFileHolderServe.ownSend", e);
        }
        ownSend.setAccessible(true);
        return invoke(ownSend, row);
    }

    /** Of the members of {@code peers}, online now, those the send goes to, in their order (OwnSend.of). */
    private static long[] of(final Object send, final long... peers) throws Exception
    {
        final Method of;
        try
        {
            of = send.getClass().getDeclaredMethod("of", long.class, long[].class);
        }
        catch (NoSuchMethodException e)
        {
            throw new AssertionError("no OwnSend.of", e);
        }
        of.setAccessible(true);
        try
        {
            return (long[]) of.invoke(send, GROUP_NUMBER, peers);
        }
        catch (InvocationTargetException e)
        {
            final Throwable cause = e.getCause();
            if (cause instanceof Error)
            {
                throw (Error) cause;
            }
            throw (Exception) cause;
        }
    }

    /** Whether rule 7 holds for the file of that send now (OwnSend.holds). */
    private static boolean holds(final Object send) throws Exception
    {
        final Method holds;
        try
        {
            holds = send.getClass().getDeclaredMethod("holds", long.class);
        }
        catch (NoSuchMethodException e)
        {
            throw new AssertionError("no OwnSend.holds", e);
        }
        holds.setAccessible(true);
        try
        {
            return (Boolean) holds.invoke(send, GROUP_NUMBER);
        }
        catch (InvocationTargetException e)
        {
            final Throwable cause = e.getCause();
            if (cause instanceof Error)
            {
                throw (Error) cause;
            }
            throw (Exception) cause;
        }
    }

    /** Whether the wake of the file of that send goes to the contacts of the member of {@code key} (OwnSend.admits). */
    private static boolean admits(final Object send, final String key) throws Exception
    {
        final Method admits;
        try
        {
            admits = send.getClass().getDeclaredMethod("admits", long.class, String.class);
        }
        catch (NoSuchMethodException e)
        {
            throw new AssertionError("no OwnSend.admits", e);
        }
        admits.setAccessible(true);
        try
        {
            return (Boolean) admits.invoke(send, GROUP_NUMBER, key);
        }
        catch (InvocationTargetException e)
        {
            final Throwable cause = e.getCause();
            if (cause instanceof Error)
            {
                throw (Error) cause;
            }
            throw (Exception) cause;
        }
    }

    /** Of the members of {@code peers}, those a new send of the row goes to. */
    private static long[] sendsTo(final GroupMessage row, final long... peers) throws Exception
    {
        return of(ownSend(row), peers);
    }

    /** GroupFileHolderServe.privateRuleSince of those rows, now. */
    private static long ruleSince(final GroupMessageTombstones.Rows rows, final long nowSeconds) throws Exception
    {
        final Method privateRuleSince;
        try
        {
            privateRuleSince = GroupFileHolderServe.class.getDeclaredMethod("privateRuleSince",
                                                                            GroupMessageTombstones.Rows.class,
                                                                            long.class);
        }
        catch (NoSuchMethodException e)
        {
            throw new AssertionError("no GroupFileHolderServe.privateRuleSince", e);
        }
        privateRuleSince.setAccessible(true);
        return (Long) invoke(privateRuleSince, rows, nowSeconds);
    }

    private static Object invoke(final Method method, final Object... args) throws Exception
    {
        try
        {
            return method.invoke(null, args);
        }
        catch (InvocationTargetException e)
        {
            final Throwable cause = e.getCause();
            if (cause instanceof Error)
            {
                throw (Error) cause;
            }
            throw (Exception) cause;
        }
    }

    private void assertKept(final String what, final Runnable change)
    {
        GroupFileHolderServe.useForTest(stub);
        stub.reset();
        stub.row = theirs(System.currentTimeMillis() / 1000L - 3600L);
        GroupFileHolderServe.checked(stub.row);
        change.run();
        assertFalse(what, GroupFileHolderServe.holds(stub.row, System.currentTimeMillis()));
        ask(ASKER_PEER, GroupFileHolderRequest.packet(FILE_ID, new int[0]));
        assertTrue(what, stub.served.isEmpty());
        assertTrue(what, stub.hashing.isEmpty());
        assertTrue(what, stub.asAuthor.isEmpty());
        stub.reset();
        stub.row = theirs(System.currentTimeMillis() / 1000L - 3600L);
    }

    private static void assertRead(final String name, final byte[] packet, final int totalChunks,
                                   final int[] expected)
    {
        assertNotNull(name, packet);
        final int[] read = GroupFileHolderRequest.read(packet, packet.length, totalChunks);
        if (expected == null)
        {
            assertNull(name, read);
        }
        else if (expected == GroupFileHolderRequest.WHOLE)
        {
            assertTrue(name, read == GroupFileHolderRequest.WHOLE);
        }
        else
        {
            assertArrayEquals(name, expected, read);
        }
    }

    private static void assertAnswer(final String name, final GroupFileHolderServe.Case c, final int expected)
    {
        assertEquals(name, expected, GroupFileHolderServe.answer(c));
    }

    /** The whole file asked by a member alone, of another member's file an hour old that nothing keeps (section 9). */
    private static GroupFileHolderServe.Case serveCase()
    {
        final GroupFileHolderServe.Case c = new GroupFileHolderServe.Case();
        c.alone = true;
        c.asksWhole = true;
        c.signature = true;
        c.hash = true;
        c.ageSeconds = 3600L;
        c.takes = true;
        return c;
    }

    /** A 02 54 whose count and chunks are written apart, as a careless writer would. */
    private static byte[] listed(final int count, final int[] chunks)
    {
        final ByteBuffer b = ByteBuffer.allocate(44 + 4 * chunks.length);
        b.put(NgcHistSigParser.MAGIC).put((byte) 0x02).put((byte) 0x54).put(FILE_ID).putInt(count);
        for (final int chunk : chunks)
        {
            b.putInt(chunk);
        }
        return b.array();
    }

    private static int[] range(final int n)
    {
        final int[] out = new int[n];
        for (int i = 0; i < n; i++)
        {
            out[i] = i;
        }
        return out;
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

    /** Another member's file that came live and keeps its signature, sent at {@code signedTs}. */
    private static GroupMessage theirs(final long signedTs)
    {
        final GroupMessage m = new GroupMessage();
        m.id = 5L;
        m.group_identifier = GROUP;
        m.msg_id_hash = FILE_HEX;
        m.direction = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        m.tox_group_peer_pubkey = AUTHOR_KEY;
        m.file_name = "photo_20261222_101500.jpg";
        m.file_name_came = m.file_name;
        m.filesize = SIZE;
        m.file_sig_ts = signedTs;
        m.file_sha256 = "5A".repeat(32);
        m.file_sig = "6B".repeat(64);
        m.file_tail_sha256 = hex(sha256(PHOTO_TAIL)).toUpperCase(Locale.ROOT);
        return m;
    }

    private static GroupMessage ours()
    {
        return ours(FILE_TS);
    }

    /** A file of ours, signed at {@code signedTs}. */
    private static GroupMessage ours(final long signedTs)
    {
        final GroupMessage m = theirs(signedTs);
        m.direction = 1;
        m.tox_group_peer_pubkey = SELF;
        return m;
    }

    /** The device a holder reads and sends through. */
    private static final class Stub implements GroupFileHolderServe.Device
    {
        GroupMessage row;
        boolean whole;
        boolean deleted;
        boolean ends;
        boolean takes;
        byte[] name;
        byte[] tail;
        boolean hashStarts;
        /** Peer numbers that are another member's now. */
        final Set<Long> gone = new HashSet<>();
        /** The members a send of the file goes to now. */
        final Set<Long> running = new HashSet<>();
        final List<String> served = new ArrayList<>();
        final List<byte[]> asAuthor = new ArrayList<>();
        final List<GroupFileHolderServe.Hashed> hashing = new ArrayList<>();
        /** KHANDAQ (GRP-28, docs/NETWORK.md rule 74): what rule 7 weighs in a private group. */
        boolean privateGroup;
        boolean visible;
        /** The privacy of the group cannot be read: a read of it fails. */
        boolean broken;
        /** When this device first saw each member there, in ms, by key; none for never. */
        final Map<String, Long> firstSeen = new HashMap<>();
        final Set<String> banned = new HashSet<>();
        /** When this device first ran with the condition of rule 7 in a private group, in Unix seconds. */
        long ruleSince;
        /** How many times rule 7 read a member's first sight or ban, or the time of the rule, since a reset. */
        int weighed;
        /** KHANDAQ (GRP-28, rule 7): the keys of more members by peer number, null for a key that cannot be read. */
        final Map<Long, String> keys = new HashMap<>();
        /** The members whose first sight cannot be read once: a read of it fails, and the next one reads it. */
        final Set<String> unreadable = new HashSet<>();
        /** How many times rule 7 read the time of the rule, a first sight and a ban, since a reset. */
        int ruleReads;
        int seenReads;
        int banReads;

        Stub()
        {
            reset();
        }

        void reset()
        {
            whole = true;
            deleted = false;
            ends = false;
            takes = true;
            name = NAME;
            tail = PHOTO_TAIL;
            hashStarts = true;
            gone.clear();
            running.clear();
            served.clear();
            asAuthor.clear();
            hashing.clear();
            privateGroup = false;
            visible = false;
            broken = false;
            firstSeen.clear();
            banned.clear();
            ruleSince = 0L;
            weighed = 0;
            keys.clear();
            unreadable.clear();
            ruleReads = 0;
            seenReads = 0;
            banReads = 0;
        }

        @Override
        public String groupId(final long groupNumber)
        {
            return (groupNumber == GROUP_NUMBER) ? GROUP : null;
        }

        @Override
        public String memberKey(final long groupNumber, final long peerId)
        {
            if (gone.contains(peerId))
            {
                return "E5".repeat(32);
            }
            if (keys.containsKey(peerId))
            {
                return keys.get(peerId);
            }
            if (peerId == ASKER_PEER)
            {
                return ASKER;
            }
            if (peerId == OTHER_PEER)
            {
                return OTHER;
            }
            return (peerId == SELF_PEER) ? SELF : null;
        }

        @Override
        public String ourKey(final long groupNumber)
        {
            return SELF;
        }

        @Override
        public GroupMessage row(final String groupId, final String fileIdHex)
        {
            return (row != null && GROUP.equals(groupId) && fileIdHex.equalsIgnoreCase(row.msg_id_hash)) ? row : null;
        }

        @Override
        public boolean whole(final GroupMessage r)
        {
            return whole;
        }

        @Override
        public boolean deleted(final GroupMessage r)
        {
            return deleted;
        }

        @Override
        public boolean ends(final GroupMessage r)
        {
            return ends;
        }

        @Override
        public boolean takes(final GroupMessage r)
        {
            return takes;
        }

        @Override
        public byte[] signedName(final String groupId, final GroupMessage r)
        {
            return name;
        }

        @Override
        public byte[] tail(final String groupId, final GroupMessage r)
        {
            return tail;
        }

        @Override
        public boolean hash(final GroupMessage r, final byte[] sha256, final GroupFileHolderServe.Hashed then)
        {
            if (!hashStarts)
            {
                return false;
            }
            hashing.add(then);
            return true;
        }

        @Override
        public void asAuthor(final long groupNumber, final long peerId, final byte[] request, final int length)
        {
            asAuthor.add(Arrays.copyOf(request, length));
        }

        @Override
        public void serve(final GroupMessage r, final long peerId, final boolean[] wanted)
        {
            if (wanted == null)
            {
                served.add(peerId + " whole");
            }
            else
            {
                final StringBuilder s = new StringBuilder();
                for (int i = 0; i < wanted.length; i++)
                {
                    if (wanted[i])
                    {
                        s.append((s.length() == 0) ? "" : ",").append(i);
                    }
                }
                served.add(peerId + " " + s);
            }
            running.add(peerId);
        }

        @Override
        public boolean serving(final GroupMessage r, final long peerId)
        {
            return running.contains(peerId);
        }

        @Override
        public boolean privateGroup(final long groupNumber)
        {
            assertEquals(GROUP_NUMBER, groupNumber);
            if (broken)
            {
                throw new IllegalStateException("the privacy of the group cannot be read");
            }
            return privateGroup;
        }

        @Override
        public boolean visible(final String groupId)
        {
            assertEquals(GROUP, groupId);
            return visible;
        }

        @Override
        public long firstSeenMs(final String groupId, final String memberKey)
        {
            weighed++;
            seenReads++;
            assertEquals(GROUP, groupId);
            if (unreadable.remove(memberKey.toUpperCase(Locale.ROOT)))
            {
                throw new IllegalStateException("the members of the group cannot be read now");
            }
            final Long ms = firstSeen.get(memberKey.toUpperCase(Locale.ROOT));
            return (ms == null) ? 0L : ms;
        }

        @Override
        public boolean banned(final String groupId, final String memberKey)
        {
            weighed++;
            banReads++;
            assertEquals(GROUP, groupId);
            return banned.contains(memberKey.toUpperCase(Locale.ROOT));
        }

        @Override
        public long privateRuleSince()
        {
            weighed++;
            ruleReads++;
            return ruleSince;
        }
    }
}
