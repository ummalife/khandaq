package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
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
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.begin;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.hex;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.jdkSign;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.jdkVerify;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.raw;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.sha256;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.single;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.utf8;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 41, DESIGN-ngc-signed-history-sync.md section 12 rule 4): the records (02 53) a serve of the history
 * sends. The 130 minutes send one in each file's place, and only a signed one before a 01 03. The long catch-up sends
 * signed ones only, under one cap with the 130 minutes. A new member's session withholds every tail and sends records
 * only for what it does not send whole. A record goes signed only when its signature verifies, as a member that gets it
 * checks it.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GroupFileRecordServerTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String ASKER = "C9".repeat(32);
    private static final long NOW_MS = 1_766_400_100_000L;
    private static final long TS = 1_766_400_000L;
    private static final byte[] AUTHOR_NAME = utf8("Member 1");
    private static final byte[] NO_BYTES_SHA256 = sha256(new byte[0]);
    private static final long CHUNKED = 400_000L;

    private KeyPair authorPair;
    private KeyPair selfPair;
    /** The history-signing keys this device learned live, by member key. */
    private final Map<String, byte[]> known = new HashMap<>();
    private final Map<String, String> tails = new TreeMap<>();
    /** The hash of the bytes of a file of ours, by row. */
    private final Map<Long, byte[]> ourHashes = new HashMap<>();
    /** The rows the history no longer serves (an end within 60 s). */
    private final Set<Long> ended = new HashSet<>();
    private final Set<Long> cancelled = new HashSet<>();
    /** The members' files this device would serve (GroupFileHolderServe.holds). */
    private final Set<Long> held = new HashSet<>();
    private final List<byte[]> sent = new ArrayList<>();
    private boolean refuse = false;
    private long nextId = 0L;

    @Before
    public void setUp() throws Exception
    {
        final KeyPairGenerator generator = KeyPairGenerator.getInstance("Ed25519");
        authorPair = generator.generateKeyPair();
        selfPair = generator.generateKeyPair();
        GroupFileSignature.useForTest(new GroupFileSignature.Rows()
        {
            @Override
            public List<GroupMessage> theirFiles(final String groupId, final String senderKey, final String fileIdHex)
            {
                return Collections.emptyList();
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
                return null;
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
                return ourHashes.get(g.id);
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
        GroupFileRecordServer.useForTest(new GroupFileRecordServer.Device()
        {
            @Override
            public boolean serves(final GroupMessage gm)
            {
                return !ended.contains(gm.id);
            }

            @Override
            public byte[] authorName(final GroupMessage gm)
            {
                return AUTHOR_NAME;
            }

            @Override
            public boolean holds(final GroupMessage gm)
            {
                return (gm.direction == 1) ? !cancelled.contains(gm.id) : held.contains(gm.id);
            }
        });
        known.put(AUTHOR, raw(authorPair));
    }

    @After
    public void tearDown()
    {
        GroupFileSignature.useForTest(null, null, null, null);
        GroupFileTails.useForTest(null);
        GroupFileRecordServer.useForTest(null);
    }

    @Test
    public void the_130_minutes_send_a_record_in_each_files_place_and_only_a_signed_one_before_a_01_03()
    {
        // Ours, of many packets: signed by its BEGIN, its poster kept, and it serves the file.
        final GroupMessage video = ours("clip.mp4", 5_000_000L, VIDEO_TAIL, TS);
        // A member's, its signature kept with the tail of its BEGIN.
        final GroupMessage photo = theirsSigned(AUTHOR, authorPair, "photo.jpg", utf8("photo.jpg"), CHUNKED,
                                                PHOTO_TAIL, TS + 1L);
        // A member's that nobody signed, or whose author this device has no key of.
        final GroupMessage unsigned = theirs(OTHER, "notes.pdf", 900_000L, TS + 2L);
        final GroupMessage unknownKey = theirsSigned(OTHER, authorPair, "c.jpg", utf8("c.jpg"), CHUNKED, PHOTO_TAIL,
                                                     TS + 3L);
        // Of one packet: the 01 03 says everything an unsigned record would.
        final GroupMessage small = theirs(OTHER, "small.jpg", 20_000L, TS + 4L);
        final GroupMessage smallSigned = theirsSigned(AUTHOR, authorPair, "v.file.m4a", utf8("v.file.m4a"), 30_000L,
                                                      new byte[0], TS + 5L);
        final GroupMessage smallOurs = ours("tiny.png", 9_000L, new byte[0], TS + 6L);
        // None: the asker's own, one of v2, a text, one the history no longer serves, one without its id.
        final GroupMessage askers = theirs(ASKER, "a.jpg", CHUNKED, TS + 7L);
        final GroupMessage v2 = theirs(AUTHOR, "big.mkv", 300L * 1024L * 1024L, TS + 8L);
        final GroupMessage text = theirs(AUTHOR, null, 0L, TS + 9L);
        text.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        final GroupMessage gone = theirs(OTHER, "gone.pdf", 900_000L, TS + 10L);
        ended.add(gone.id);
        final GroupMessage noId = theirs(OTHER, "x.pdf", 900_000L, TS + 11L);
        noId.msg_id_hash = "-1";

        final GroupFileRecordServer.Plan plan = GroupFileRecordServer.ofRecent(
                GROUP, ASKER, Arrays.asList(video, photo, unsigned, unknownKey, small, smallSigned, smallOurs, askers,
                                            v2, text, gone, noId), this::send);
        for (final GroupMessage m : Arrays.asList(video, photo, unsigned, unknownKey, smallSigned, smallOurs))
        {
            assertTrue(plan.has(m));
        }
        for (final GroupMessage m : Arrays.asList(small, askers, v2, text, gone, noId))
        {
            assertFalse(plan.has(m));
            assertFalse(plan.send(m));
        }
        assertEquals(6, plan.left());
        assertTrue(sent.isEmpty());

        assertTrue(plan.send(video));
        GroupFileRecord.Record r = lastRecord();
        assertEquals(GroupFileRecord.FLAG_SIGNED | GroupFileRecord.FLAG_HOLDS, r.flags);
        assertEquals(video.msg_id_hash, r.fileIdHex);
        assertEquals(SELF, r.authorHex);
        assertEquals(TS, r.ts);
        assertArrayEquals(AUTHOR_NAME, r.authorName);
        assertEquals(5_000_000L, r.size);
        assertArrayEquals(utf8("clip.mp4"), r.name);
        assertArrayEquals(VIDEO_TAIL, r.tail);
        assertArrayEquals(sha256(VIDEO_TAIL), r.tailSha256);
        assertTrue(verifies(r, selfPair));
        // Once a serve.
        assertFalse(plan.send(video));
        assertEquals(1, sent.size());

        assertTrue(plan.send(photo));
        r = lastRecord();
        assertEquals(GroupFileRecord.FLAG_SIGNED, r.flags);
        assertEquals(AUTHOR, r.authorHex);
        assertEquals(TS + 1L, r.ts);
        assertArrayEquals(PHOTO_TAIL, r.tail);
        assertTrue(verifies(r, authorPair));

        // Unsigned: no hash, no signature, no tail, dated by the row.
        for (final GroupMessage m : Arrays.asList(unsigned, unknownKey))
        {
            assertTrue(plan.send(m));
            r = lastRecord();
            assertEquals(0, r.flags);
            assertNull(r.sha256);
            assertNull(r.sig);
            assertEquals(m.sent_timestamp / 1000L, r.ts);
        }
        assertArrayEquals(NO_BYTES_SHA256, recordOf(unsigned).tailSha256);
        assertEquals(0, recordOf(unsigned).tail.length);
        // A signature this device cannot check goes as unsigned, but the tail it keeps still goes with it.
        assertArrayEquals(PHOTO_TAIL, recordOf(unknownKey).tail);

        assertTrue(plan.send(smallSigned));
        r = lastRecord();
        assertEquals(GroupFileRecord.FLAG_SIGNED, r.flags);
        assertArrayEquals(NO_BYTES_SHA256, r.tailSha256);
        assertTrue(verifies(r, authorPair));
        assertTrue(plan.send(smallOurs));
        assertTrue(verifies(lastRecord(), selfPair));
        assertEquals(0, plan.left());
        assertEquals(6, plan.sent());
    }

    @Test
    public void a_record_goes_signed_only_over_the_bytes_that_were_signed()
    {
        // Our names over 255 bytes: a BEGIN cuts them, inside a character too; a 01 11 goes as image.jpg.
        final String longName = "a".repeat(254) + "\u00e9.jpg";
        final GroupMessage cut = ours(longName, CHUNKED, PHOTO_TAIL, TS);
        final GroupMessage single = ours(longName, 9_000L, new byte[0], TS + 1L);
        // A member's name kept as it came, though it was signed with blanks around it: the record cannot say them.
        final GroupMessage trimmed = theirsSigned(AUTHOR, authorPair, "photo.jpg", utf8(" photo.jpg "), CHUNKED,
                                                  PHOTO_TAIL, TS + 2L);
        final GroupMessage trimmedSmall = theirsSigned(AUTHOR, authorPair, "s.jpg", utf8(" s.jpg"), 9_000L,
                                                       new byte[0], TS + 3L);
        // Kept under another name than it came with: the one it came with goes.
        final GroupMessage renamed = theirsSigned(AUTHOR, authorPair, "came.jpg", utf8("came.jpg"), CHUNKED,
                                                  PHOTO_TAIL, TS + 4L);
        renamed.file_name = "came (1).jpg";
        // Its signature, but another time on the row than the signed one.
        final GroupMessage moved = theirsSigned(AUTHOR, authorPair, "m.jpg", utf8("m.jpg"), CHUNKED, PHOTO_TAIL,
                                                TS + 5L);
        moved.file_sig_ts = TS + 6L;

        final GroupFileRecordServer.Plan plan = GroupFileRecordServer.ofRecent(
                GROUP, ASKER, Arrays.asList(cut, single, trimmed, trimmedSmall, renamed, moved), this::send);
        assertFalse(plan.has(trimmedSmall));

        assertTrue(plan.send(cut));
        GroupFileRecord.Record r = lastRecord();
        assertTrue(r.signed());
        assertArrayEquals(Arrays.copyOf(utf8(longName), 255), r.name);
        assertTrue(verifies(r, selfPair));

        assertTrue(plan.send(single));
        r = lastRecord();
        assertTrue(r.signed());
        assertArrayEquals(utf8("image.jpg"), r.name);
        assertTrue(verifies(r, selfPair));

        assertTrue(plan.send(trimmed));
        r = lastRecord();
        assertFalse(r.signed());
        assertArrayEquals(utf8("photo.jpg"), r.name);

        assertTrue(plan.send(renamed));
        r = lastRecord();
        assertTrue(r.signed());
        assertArrayEquals(utf8("came.jpg"), r.name);
        assertTrue(verifies(r, authorPair));

        assertTrue(plan.send(moved));
        assertFalse(lastRecord().signed());
    }

    @Test
    public void it_says_it_holds_ours_not_cancelled_and_a_members_file_it_would_serve()
    {
        final GroupMessage kept = ours("a.mp4", CHUNKED, VIDEO_TAIL, TS);
        final GroupMessage stopped = ours("b.mp4", CHUNKED, VIDEO_TAIL, TS + 1L);
        cancelled.add(stopped.id);
        final GroupMessage member = theirsSigned(AUTHOR, authorPair, "c.jpg", utf8("c.jpg"), CHUNKED, PHOTO_TAIL,
                                                 TS + 2L);
        final GroupMessage served = theirsSigned(AUTHOR, authorPair, "e.jpg", utf8("e.jpg"), CHUNKED, PHOTO_TAIL,
                                                 TS + 4L);
        held.add(served.id);
        final GroupFileRecordServer.Plan plan =
                GroupFileRecordServer.ofRecent(GROUP, ASKER, Arrays.asList(kept, stopped, member, served),
                                               this::send);
        plan.send(kept);
        assertTrue(lastRecord().holds());
        plan.send(stopped);
        assertFalse(lastRecord().holds());
        plan.send(member);
        assertFalse(lastRecord().holds());
        // Section 12 rule 7: a member's file it holds whole, with the signed hash, and serves (GroupFileHolderTest).
        plan.send(served);
        assertTrue(lastRecord().holds());
        assertTrue(lastRecord().signed());
        assertFalse(plan.refused());

        // A record toxcore refused is not counted, does not go again, and says so: a session stops (its rule 23).
        final GroupMessage another = ours("d.mp4", CHUNKED, VIDEO_TAIL, TS + 3L);
        final GroupFileRecordServer.Plan next =
                GroupFileRecordServer.ofRecent(GROUP, ASKER, Collections.singletonList(another), this::send);
        refuse = true;
        assertFalse(next.send(another));
        assertTrue(next.refused());
        refuse = false;
        assertFalse(next.send(another));
        assertEquals(0, next.sent());
        // One that has no record refuses nothing.
        final GroupFileRecordServer.Plan none =
                GroupFileRecordServer.ofRecent(GROUP, ASKER, Collections.singletonList(another), this::send);
        assertFalse(none.send(member));
        assertFalse(none.refused());
    }

    @Test
    public void the_long_catch_up_sends_signed_records_only_under_one_cap_with_the_130_minutes()
    {
        final List<GroupMessage> recent = new ArrayList<>();
        for (int i = 0; i < 40; i++)
        {
            recent.add(theirs(OTHER, "r" + i + ".pdf", 900_000L, TS + 10_000L + i));
        }
        final List<GroupMessage> older = new ArrayList<>();
        for (int i = 0; i < 30; i++)
        {
            older.add(theirsSigned(AUTHOR, authorPair, "o" + i + ".jpg", utf8("o" + i + ".jpg"), CHUNKED,
                                   new byte[0], TS + i));
        }
        // Unsigned, and of one packet but signed: the catch-up sends no 01 03, so the record goes alone.
        final GroupMessage olderUnsigned = theirs(OTHER, "u.pdf", 900_000L, TS + 100L);
        final GroupMessage olderSmall = theirsSigned(AUTHOR, authorPair, "s.jpg", utf8("s.jpg"), 9_000L,
                                                     new byte[0], TS + 101L);
        final GroupMessage olderSmallUnsigned = theirs(OTHER, "su.jpg", 9_000L, TS + 102L);
        older.add(olderUnsigned);
        older.add(olderSmall);
        older.add(olderSmallUnsigned);

        final GroupFileRecordServer.Plan plan = GroupFileRecordServer.ofServe(GROUP, ASKER, recent, older,
                                                                              this::send);
        // 64 in all: the 40 of the 130 minutes, then the newest 24 signed ones of the catch-up.
        assertEquals(64, plan.left());
        for (final GroupMessage m : recent)
        {
            assertTrue(plan.has(m));
        }
        assertTrue(plan.has(olderSmall));
        assertFalse(plan.has(olderUnsigned));
        assertFalse(plan.has(olderSmallUnsigned));
        for (int i = 0; i < 30; i++)
        {
            assertEquals("older " + i, i >= 7, plan.has(older.get(i)));
        }
        assertTrue(plan.send(olderSmall));
        assertTrue(lastRecord().signed());
    }

    @Test
    public void a_serve_sends_the_newest_64_with_their_tails_within_512_KiB_and_the_one_stored_last_first()
    {
        final List<GroupMessage> rows = new ArrayList<>();
        for (int i = 0; i < 70; i++)
        {
            final byte[] tail = new byte[GroupFileSignature.MAX_TAIL];
            Arrays.fill(tail, (byte) i);
            rows.add(theirsSigned(AUTHOR, authorPair, "p" + i + ".jpg", utf8("p" + i + ".jpg"), CHUNKED, tail,
                                  TS + i));
        }
        // Stored newest first: the serve gives them in its own order, the cap goes by time.
        Collections.reverse(rows);
        final GroupFileRecordServer.Plan plan = GroupFileRecordServer.ofRecent(GROUP, ASKER, rows, this::send);
        assertEquals(64, plan.left());
        int withTail = 0;
        int withheld = 0;
        for (final GroupMessage m : plan.due(null))
        {
            assertTrue(plan.send(m));
            final GroupFileRecord.Record r = lastRecord();
            final int age = (int) (TS + 69L - r.ts);
            assertTrue(age < 64);
            if (age < 42)
            {
                assertFalse(r.withheld());
                assertEquals(GroupFileSignature.MAX_TAIL, r.tail.length);
                withTail++;
            }
            else
            {
                assertTrue(r.withheld());
                assertEquals(0, r.tail.length);
                assertFalse(Arrays.equals(NO_BYTES_SHA256, r.tailSha256));
                withheld++;
            }
            assertTrue(verifies(r, authorPair));
        }
        assertEquals(42, withTail);
        assertEquals(22, withheld);
        // Oldest first.
        assertEquals(TS + 6L, GroupFileRecord.read(sent.get(0), sent.get(0).length).ts);

        // Two files of the same time at the edge of the cap: the one stored last gets the record.
        final List<GroupMessage> tie = new ArrayList<>();
        final GroupMessage first = theirs(OTHER, "first.pdf", 900_000L, TS);
        final GroupMessage second = theirs(OTHER, "second.pdf", 900_000L, TS);
        tie.add(first);
        tie.add(second);
        for (int i = 1; i <= 63; i++)
        {
            tie.add(theirs(OTHER, "t" + i + ".pdf", 900_000L, TS + i));
        }
        final GroupFileRecordServer.Plan edge = GroupFileRecordServer.ofRecent(GROUP, ASKER, tie, this::send);
        assertEquals(64, edge.left());
        assertFalse(edge.has(first));
        assertTrue(edge.has(second));
    }

    @Test
    public void a_session_withholds_every_tail_and_sends_records_of_what_it_does_not_send_whole_in_place()
    {
        // In the order of time: what goes as a preview or not at all gets a record, what goes whole none.
        final GroupMessage picture = theirsSigned(AUTHOR, authorPair, "p.jpg", utf8("p.jpg"), CHUNKED, PHOTO_TAIL,
                                                  TS);
        final GroupMessage video = ours("v.mp4", 5_000_000L, VIDEO_TAIL, TS + 10L);
        final GroupMessage whole = theirs(OTHER, "w.pdf", 36_701L, TS + 20L);
        final GroupMessage voice = theirs(OTHER, "a.file.m4a", 1_048_576L, TS + 30L);
        final GroupMessage longVoice = theirs(OTHER, "b.file.m4a", 1_048_577L, TS + 40L);
        final GroupMessage document = theirs(OTHER, "d.pdf", 36_702L, TS + 50L);
        final GroupMessage askers = theirs(ASKER, "mine.pdf", CHUNKED, TS + 60L);
        final List<GroupMessage> window = Arrays.asList(picture, video, whole, voice, longVoice, document, askers);

        final GroupFileRecordServer.Plan plan = GroupFileRecordServer.ofSession(GROUP, ASKER, window, this::send);
        assertEquals(4, plan.left());
        assertFalse(plan.has(whole));
        assertFalse(plan.has(voice));
        assertFalse(plan.has(askers));
        // What is due before a row, by time and then as stored; all that is left at the end.
        assertEquals(Arrays.asList(picture, video), plan.due(whole));
        assertEquals(Collections.singletonList(picture), plan.due(video));
        assertTrue(plan.due(picture).isEmpty());
        assertEquals(Arrays.asList(picture, video, longVoice, document), plan.due(null));

        assertTrue(plan.send(picture));
        GroupFileRecord.Record r = lastRecord();
        assertEquals(GroupFileRecord.FLAG_SIGNED | GroupFileRecord.FLAG_WITHHELD, r.flags);
        assertEquals(0, r.tail.length);
        assertArrayEquals(sha256(PHOTO_TAIL), r.tailSha256);
        assertTrue(verifies(r, authorPair));
        assertTrue(plan.send(video));
        r = lastRecord();
        assertEquals(GroupFileRecord.FLAG_SIGNED | GroupFileRecord.FLAG_HOLDS | GroupFileRecord.FLAG_WITHHELD,
                     r.flags);
        assertTrue(verifies(r, selfPair));
        // A row that may no longer go takes its record with it.
        plan.drop(longVoice);
        assertEquals(Collections.singletonList(document), plan.due(null));
        assertTrue(plan.send(document));
        r = lastRecord();
        assertEquals(0, r.flags);
        assertArrayEquals(NO_BYTES_SHA256, r.tailSha256);
        assertEquals(0, plan.left());
    }

    @Test
    public void the_window_of_a_session_is_that_of_its_rows()
    {
        final long now = NOW_MS / 1000L;
        final long since = now - 3_600L;
        assertTrue(NewMemberHistory.mayGo(windowRow(since, true, false), since, 0L, now));
        assertTrue(NewMemberHistory.mayGo(windowRow(now + 299L, true, false), since, 0L, now));
        assertFalse(NewMemberHistory.mayGo(windowRow(now + 300L, true, false), since, 0L, now));
        assertFalse(NewMemberHistory.mayGo(windowRow(since - 1L, true, false), since, 0L, now));
        assertFalse(NewMemberHistory.mayGo(windowRow(now - 10L, true, false), since, now - 10L, now));
        assertFalse(NewMemberHistory.mayGo(windowRow(now - 10L, false, false), since, 0L, now));
        assertFalse(NewMemberHistory.mayGo(windowRow(now - 10L, true, true), since, 0L, now));
        assertFalse(NewMemberHistory.mayGo(windowRow(now - NewMemberHistory.WINDOW_SECONDS - 1L, true, false), 0L,
                                           0L, now));
    }

    @Test
    public void it_is_wired_into_the_130_minutes_and_a_new_members_session()
    {
        final String helper = read(JAVA + "HelperGroup.java");
        assertInOrder(bare(body(helper, "static void sync_group_message_history(final long group_number, final long "
                                        + "peer_id, final long long_since)")),
                      "Iterator<com.zoffcc.applications.sorm.GroupMessage>i1=rows_of_serve.iterator();",
                      "finalGroupFileRecordServer.Planfile_records=GroupFileRecordServer.ofServe(group_identifier,"
                      + "peer_pubkey,rows_of_serve,long_part.files,packet->GroupFileRecordServer.toMember("
                      + "group_identifier,peer_pubkey,packet));",
                      "if(!NgcHistoryServePolicy.isServable(gm)){continue;}if(!AutoDeleteGroup.serves(gm)){continue;}",
                      "if(NgcGroupFileTransfer.shouldUseChunkedTransfer(syncFileSize)){if(file_records.has(gm))"
                      + "{AutoDeleteGroup.beforeServe(group_identifier,peer_pubkey,gm);file_records.send(gm);}"
                      + "continue;}",
                      "AutoDeleteGroup.beforeServe(group_identifier,peer_pubkey,gm);file_records.send(gm);"
                      + "send_ngch_syncfile(group_identifier,peer_pubkey,gm);",
                      // KHANDAQ (docs/NETWORK.md C6 rule 36): the long part after it, each file as its record alone,
                      // asked of the group's moderation as it goes (GRP-33).
                      "for(finalGroupMessagegm:long_part.rows){try{if(!AutoDeleteGroup.serves(gm)){"
                      + "file_records.drop(gm);continue;}if(!GroupModeration.serves(gm)){file_records.drop(gm);"
                      + "continue;}if(gm.TRIFA_MESSAGE_TYPE==TRIFA_MSG_FILE.value){"
                      + "if(file_records.has(gm)){AutoDeleteGroup.beforeServe(group_identifier,peer_pubkey,gm);"
                      + "file_records.send(gm);}continue;}");

        final String server = read(JAVA + "NewMemberHistoryServer.java");
        assertInOrder(bare(body(server, "private static void answer(")),
                      "selection=NewMemberHistory.select(stored,request.since,request.until,request.most,nowSeconds);",
                      "if(NewMemberHistory.mayGo(row,request.since,request.until,nowSeconds)){window.add("
                      + "(GroupMessage)row.tag);}",
                      "serve(context,groupNumber,groupId,asker,request.session,chosen,window);");
        assertInOrder(bare(body(server, "private static void serve(")),
                      "finalGroupFileRecordServer.Planrecords=GroupFileRecordServer.ofSession(groupId,asker,window,"
                      + "packet->send(groupId,asker,packet));",
                      "finalGroupMessagegm=(GroupMessage)pick.row.tag;finalintbefore=sendRecords(groupId,asker,"
                      + "records,records.due(gm));if(before==RECORDS_LEFT){return;}if(before==RECORDS_REFUSED){"
                      + "status=NewMemberHistory.STATUS_STOPPED;break;}if(!AutoDeleteGroup.serves(gm)){"
                      + "records.drop(gm);continue;}if(!GroupModeration.serves(gm)){records.drop(gm);continue;}"
                      + "AutoDeleteGroup.beforeServe(groupId,asker,gm);"
                      + "if(pick.form==NewMemberHistory.FORM_PREVIEW&&records.has(gm)){pause(50,50);"
                      + "if(!records.send(gm)&&records.refused()){status=NewMemberHistory.STATUS_STOPPED;break;}}"
                      + "finalbooleanok;switch(pick.form)",
                      "default:pause(100,100);ok=sendPreview(groupId,asker,session,gm);",
                      "if(status==NewMemberHistory.STATUS_COMPLETE){finalintafter=sendRecords(groupId,asker,"
                      + "records,records.due(null));if(after==RECORDS_LEFT){return;}if(after==RECORDS_REFUSED){"
                      + "status=NewMemberHistory.STATUS_STOPPED;}}send(groupId,asker,NewMemberHistory.end(session,"
                      + "status,sent,newest));");
        assertInOrder(bare(body(server, "private static int sendRecords(")),
                      "if(HelperGroup.get_group_peernum_from_peer_pubkey(groupId,asker)<0){returnRECORDS_LEFT;}"
                      + "if(!AutoDeleteGroup.serves(gm)){records.drop(gm);continue;}"
                      + "if(!GroupModeration.serves(gm)){records.drop(gm);continue;}"
                      + "AutoDeleteGroup.beforeServe(groupId,asker,gm);pause(50,50);if(!records.send(gm)&&"
                      + "records.refused()){returnRECORDS_REFUSED;}",
                      "returnRECORDS_SENT;");
        // A file with a record of a session goes as a preview or not at all: never whole, never as a voice note. So
        // the preview is the only form a record goes right before.
        for (final long size : new long[]{36_702L, 1_048_576L, 1_048_577L, 5_000_000L})
        {
            for (final String name : new String[]{"p.jpg", "d.pdf", "v.mp4", "a.file.m4a"})
            {
                if (NewMemberHistory.isVoiceNote(name) && size <= NewMemberHistory.VOICE_MAX)
                {
                    continue;
                }
                final int form = NewMemberHistory.formOf(new NewMemberHistory.Row(
                        TS, false, size, name, NewMemberHistory.isPhoto(name) ? NewMemberHistory.PREVIEW_MAX : -1L,
                        true, false, false, false, true, null));
                assertTrue(name + " " + size, form == NewMemberHistory.FORM_PREVIEW || form < 0);
            }
        }
    }

    // ---- values ----

    private boolean send(final byte[] packet)
    {
        if (refuse)
        {
            return false;
        }
        sent.add(packet);
        return true;
    }

    private GroupFileRecord.Record lastRecord()
    {
        final byte[] p = sent.get(sent.size() - 1);
        final GroupFileRecord.Record r = GroupFileRecord.read(p, p.length);
        assertNotNull(r);
        return r;
    }

    /** The record of the row among those that went. */
    private GroupFileRecord.Record recordOf(final GroupMessage m)
    {
        for (final byte[] p : sent)
        {
            final GroupFileRecord.Record r = GroupFileRecord.read(p, p.length);
            if (r != null && r.fileIdHex.equals(m.msg_id_hash))
            {
                return r;
            }
        }
        throw new AssertionError("no record of " + m.msg_id_hash);
    }

    /** Whether a member that knows the author's key takes the record's signature (section 12 rule 5). */
    private static boolean verifies(final GroupFileRecord.Record r, final KeyPair pair)
    {
        final byte[] pre = GroupFileSignature.preimageOfTailHash(NgcHskStore.fromHex(GROUP), r.authorPub, r.fileId,
                                                                 r.ts, r.size, r.sha256, r.name, r.tailSha256);
        return pre != null && r.sig != null && jdkVerify(raw(pair), pre, r.sig);
    }

    private GroupMessage row(final String author, final int direction, final String name, final long size,
                             final long ts)
    {
        final GroupMessage m = new GroupMessage();
        m.id = ++nextId;
        m.group_identifier = GROUP;
        m.tox_group_peer_pubkey = author;
        m.direction = direction;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        m.msg_id_hash = String.format(Locale.ROOT, "FF%062X", m.id);
        m.file_name = name;
        m.file_name_came = (direction == 0) ? name : null;
        m.filesize = size;
        m.sent_timestamp = ts * 1000L;
        return m;
    }

    private GroupMessage theirs(final String author, final String name, final long size, final long ts)
    {
        return row(author, 0, name, size, ts);
    }

    /** A member's file whose signature this device kept (rule 3) over the name its BEGIN carried, with its tail. */
    private GroupMessage theirsSigned(final String author, final KeyPair pair, final String name,
                                      final byte[] signedName, final long size, final byte[] tail, final long ts)
    {
        final GroupMessage m = theirs(author, name, size, ts);
        final byte[] sha = sha256(utf8("the bytes of " + m.msg_id_hash));
        final byte[] pre = GroupFileSignature.preimage(NgcHskStore.fromHex(GROUP), NgcHskStore.fromHex(author),
                                                       NgcHskStore.fromHex(m.msg_id_hash), ts, size, sha,
                                                       signedName, tail);
        assertNotNull(pre);
        m.file_sig_ts = ts;
        m.file_sha256 = hex(sha);
        m.file_sig = hex(jdkSign(pair, pre));
        m.file_tail_sha256 = hex(sha256(tail));
        GroupFileTails.keep(GROUP, m.msg_id_hash, tail, NOW_MS);
        return m;
    }

    /** A file of ours as it went: signed with its BEGIN (rule 2), or with its 01 11 for a file of one packet. */
    private GroupMessage ours(final String name, final long size, final byte[] tail, final long created)
    {
        final GroupMessage g = row(SELF, 1, name, size, created);
        final byte[] id = NgcHskStore.fromHex(g.msg_id_hash);
        final byte[] utf8 = utf8(name);
        if (NgcGroupFileTransfer.shouldUseChunkedTransfer(size))
        {
            // As a BEGIN cuts its name (NgcGroupFileTransfer.putFilename).
            final byte[] cut = Arrays.copyOf(utf8, Math.min(255, utf8.length));
            ourHashes.put(g.id, sha256(utf8("our bytes " + g.id)));
            assertNotNull(GroupFileSignature.forOurBegin(g, begin(id, created, cut, size, tail)));
        }
        else
        {
            // As send_group_image: a name over 255 bytes goes as image.jpg.
            final byte[] sent = (utf8.length <= 255) ? utf8 : utf8("image.jpg");
            assertNotNull(GroupFileSignature.forOurSingle(g, single(id, created, sent, new byte[(int) size])));
        }
        return g;
    }

    private static NewMemberHistory.Row windowRow(final long ts, final boolean firstHand, final boolean privateRow)
    {
        return new NewMemberHistory.Row(ts, false, 1L, "f.pdf", -1L, firstHand, privateRow, false, false, true,
                                        null);
    }
}
