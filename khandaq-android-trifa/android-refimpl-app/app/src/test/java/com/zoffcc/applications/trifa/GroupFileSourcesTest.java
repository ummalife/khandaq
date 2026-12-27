package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.trifa.GroupModerationRules.Entry;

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
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.AUTHOR;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.GROUP;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.OTHER;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.PHOTO_TAIL;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.VIDEO_TAIL;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.hex;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.jdkSign;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.jdkVerify;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.raw;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.sha256;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.utf8;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 41, DESIGN-ngc-signed-history-sync.md section 12 rule 6): the bytes of a row of the history that keeps
 * its author's signature come from its sources, one at a time: the member whose record made the row when it holds the
 * file, the author, the other members that hold it. The member asked stays the source while it is one; bytes with
 * another hash name the member that sent them; with no source left the file stops until a tap or a source comes. The
 * order is that of the source cases of ngc_histsync_vectors.py. A file that the group's moderation keeps out
 * (docs/GROUP-MODERATION.md rule 36), as a ban older than the file leaves its row, has no source while the entry holds.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GroupFileSourcesTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String FILE = "5A".repeat(32);
    private static final String HOLDER_1 = "C1".repeat(32);
    private static final String HOLDER_2 = "C2".repeat(32);
    private static final long NOW_MS = 1_766_400_000_000L;
    private static final String PHOTO_NAME = "photo_20261222_101500.jpg";

    private final Set<String> inGroup = new HashSet<>();

    @Before
    public void setUp()
    {
        GroupFileSources.clearForTest();
        inGroup.addAll(Arrays.asList(AUTHOR, OTHER, HOLDER_1, HOLDER_2));
    }

    @After
    public void tearDown()
    {
        GroupFileSources.clearForTest();
        GroupFileSignature.useForTest(null, null, null, null);
        GroupModeration.use(null);
    }

    @Test
    public void the_sources_of_a_file_are_those_of_the_source_cases()
    {
        assertSources("source-relayer-first", new Case(), "relayer 02 54", "author 01 14", "holder-1 02 54");
        Case c = new Case();
        c.inGroup = list("author", "holder-1");
        assertSources("source-relayer-away", c, "author 01 14", "holder-1 02 54");
        c = new Case();
        c.relayerHolds = false;
        assertSources("source-relayer-holds-not", c, "author 01 14", "holder-1 02 54");
        c = new Case();
        c.inGroup = list("relayer", "holder-1");
        assertSources("source-author-away", c, "relayer 02 54", "holder-1 02 54");
        c = new Case();
        c.wrong = list("relayer");
        assertSources("source-wrong-bytes", c, "author 01 14", "holder-1 02 54");
        c = new Case();
        c.wrong = list("author");
        assertSources("source-author-wrong-bytes", c, "relayer 02 54", "holder-1 02 54");
        c = new Case();
        c.silent = list("relayer");
        assertSources("source-silence", c, "author 01 14", "holder-1 02 54");
        c = new Case();
        c.silent = list("relayer", "author", "holder-1");
        assertSources("source-all-silent", c);
        c = new Case();
        c.signed = false;
        assertSources("source-unsigned", c, "author 01 14");
        c = new Case();
        c.signed = false;
        c.inGroup = list("relayer", "holder-1");
        assertSources("source-unsigned-author-away", c);
        c = new Case();
        c.holders = new ArrayList<>();
        for (int i = 1; i <= 9; i++)
        {
            c.holders.add("holder-" + i);
        }
        c.inGroup = new ArrayList<>(c.holders);
        c.inGroup.addAll(list("author", "relayer"));
        assertSources("source-eight-holders", c, "relayer 02 54", "author 01 14", "holder-1 02 54", "holder-2 02 54",
                      "holder-3 02 54", "holder-4 02 54", "holder-5 02 54", "holder-6 02 54", "holder-7 02 54");
        c = new Case();
        c.relayer = "author";
        c.inGroup = list("author", "holder-1");
        assertSources("source-author-relays", c, "author 01 14", "holder-1 02 54");
        c = new Case();
        c.holders = list("holder-1", "author", "relayer", "holder-1", "holder-2");
        c.inGroup = list("author", "relayer", "holder-1", "holder-2");
        assertSources("source-named-twice", c, "relayer 02 54", "author 01 14", "holder-1 02 54", "holder-2 02 54");
        c = new Case();
        c.current = "author";
        assertSources("source-asked-stays", c, "author 01 14", "relayer 02 54", "holder-1 02 54");
        c = new Case();
        c.current = "relayer";
        c.silent = list("relayer");
        assertSources("source-asked-silent", c, "author 01 14", "holder-1 02 54");
    }

    @Test
    public void a_record_that_says_it_holds_the_file_makes_its_member_a_source_in_its_place()
    {
        final GroupMessage row = row();
        assertTrue(GroupFileSources.sourced(row));
        // Before any record: its author alone.
        assertEquals(AUTHOR, pick(row));

        GroupFileSources.clearForTest();
        // The record that made the row, then another member's; the author's own, one that does not hold the file and
        // one of a member named again change nothing.
        came(OTHER, true, true);
        came(HOLDER_1, true, false);
        came(AUTHOR, true, false);
        came(HOLDER_2, false, false);
        came(OTHER, true, false);
        assertEquals(OTHER, pick(row));
        inGroup.remove(OTHER);
        assertEquals(AUTHOR, pick(row));
        inGroup.remove(AUTHOR);
        assertEquals(HOLDER_1, pick(row));
        inGroup.remove(HOLDER_1);
        assertNull(pick(row));

        // At most 8 holders besides its author, the first that said so, for 24 hours from the first.
        GroupFileSources.clearForTest();
        inGroup.clear();
        final List<String> nine = new ArrayList<>();
        for (int i = 1; i <= 9; i++)
        {
            nine.add(String.format(Locale.ROOT, "%02X", 0xD0 + i).repeat(32));
        }
        came(OTHER, true, true);
        for (final String holder : nine)
        {
            came(holder, true, false);
        }
        inGroup.add(nine.get(6));
        assertEquals(nine.get(6), pick(row));
        inGroup.clear();
        inGroup.add(nine.get(7));
        assertNull(pick(row));
        inGroup.add(nine.get(6));
        assertNull(GroupFileSources.pick(row, inGroup::contains, NOW_MS + GroupFileSources.HOLDERS_KEPT_MS));
        inGroup.add(AUTHOR);
        assertEquals(AUTHOR, GroupFileSources.pick(row, inGroup::contains, NOW_MS + GroupFileSources.HOLDERS_KEPT_MS));

        // Only a row of the history that keeps its author's signature, of a file of v1, takes its bytes from them.
        GroupMessage other = row();
        other.file_sig = null;
        assertFalse(GroupFileSources.sourced(other));
        other = row();
        other.was_synced = false;
        assertFalse(GroupFileSources.sourced(other));
        other = row();
        other.direction = 1;
        assertFalse(GroupFileSources.sourced(other));
        other = row();
        other.filesize = 200L * 1024L * 1024L + 1L;
        assertFalse(GroupFileSources.sourced(other));
        other = row();
        other.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        assertFalse(GroupFileSources.sourced(other));
        assertFalse(GroupFileSources.sourced(null));
    }

    @Test
    public void the_member_asked_stays_the_source_while_it_is_one()
    {
        final GroupMessage row = row();
        came(OTHER, true, true);
        came(HOLDER_1, true, false);
        inGroup.remove(OTHER);
        assertEquals(AUTHOR, pick(row));
        // The first of the order back: the author keeps the file.
        inGroup.add(OTHER);
        assertEquals(AUTHOR, pick(row));
        assertTrue(GroupFileSources.hasSource(row, inGroup::contains, NOW_MS));
        // Silent for a minute: the first of the order that is a source.
        GroupFileSources.silent(row);
        assertEquals(OTHER, pick(row));
        GroupFileSources.silent(row);
        assertEquals(HOLDER_1, pick(row));
        GroupFileSources.silent(row);
        assertNull(pick(row));
        assertTrue(GroupFileSources.stopped(row));
        assertFalse(GroupFileSources.hasSource(row, inGroup::contains, NOW_MS));

        // A tap, or a source that comes: from the first again.
        assertEquals(Collections.singletonList(FILE), GroupFileSources.filesOf(GROUP, HOLDER_1));
        assertEquals(Collections.singletonList(FILE), GroupFileSources.filesOf(GROUP, AUTHOR));
        assertTrue(GroupFileSources.filesOf(GROUP, HOLDER_2).isEmpty());
        assertTrue(GroupFileSources.filesOf("0F".repeat(32), HOLDER_1).isEmpty());
        GroupFileSources.askedAgain(GROUP, FILE);
        assertFalse(GroupFileSources.stopped(row));
        assertEquals(OTHER, pick(row));
    }

    @Test
    public void bytes_with_another_hash_name_the_member_that_sent_them()
    {
        final GroupMessage row = row();
        came(OTHER, true, true);
        came(HOLDER_1, true, false);
        assertEquals(OTHER, pick(row));
        GroupFileSources.bytesCome(row, OTHER, false);
        // Another source is asked only once the bytes of this one go.
        assertTrue(GroupFileSources.otherBytes(row, AUTHOR));
        assertFalse(GroupFileSources.otherBytes(row, OTHER));
        assertEquals(OTHER, GroupFileSources.wrongBytes(GROUP, FILE));
        assertFalse(GroupFileSources.otherBytes(row, AUTHOR));
        assertEquals(AUTHOR, pick(row));
        assertFalse(GroupFileSources.filesOf(GROUP, OTHER).contains(FILE));

        // The author's bytes too.
        GroupFileSources.bytesCome(row, AUTHOR, false);
        assertEquals(AUTHOR, GroupFileSources.wrongBytes(GROUP, FILE));
        assertEquals(HOLDER_1, pick(row));
        // A tap asks from the first again, but not of a member that sent bytes with another hash.
        GroupFileSources.askedAgain(GROUP, FILE);
        assertEquals(HOLDER_1, pick(row));

        // Bytes from before this run, or another member's with them, are nobody's: none is blamed for them.
        GroupFileSources.bytesCome(row, HOLDER_1, true);
        assertFalse(GroupFileSources.otherBytes(row, HOLDER_2));
        assertNull(GroupFileSources.wrongBytes(GROUP, FILE));
        assertEquals(HOLDER_1, pick(row));
        GroupFileSources.bytesCome(row, HOLDER_1, false);
        GroupFileSources.bytesCome(row, HOLDER_1, true);
        assertTrue(GroupFileSources.otherBytes(row, HOLDER_2));
        GroupFileSources.bytesDropped(row);
        assertFalse(GroupFileSources.otherBytes(row, HOLDER_2));
        // A row that keeps no signature has no sources.
        final GroupMessage live = row();
        live.was_synced = false;
        GroupFileSources.clearForTest();
        GroupFileSources.bytesCome(live, HOLDER_1, false);
        assertFalse(GroupFileSources.otherBytes(live, AUTHOR));
    }

    @Test
    public void a_begin_or_a_chunk_of_such_a_row_comes_from_the_source_asked_alone()
    {
        final GroupMessage row = row();
        came(OTHER, true, true);
        // Nothing asked yet: its author's BEGIN, as before; no chunk opens it without a BEGIN.
        assertFalse(GroupFileSources.notAsked(row, AUTHOR));
        assertFalse(GroupFileSources.chunksOpen(row, AUTHOR));
        assertEquals(OTHER, pick(row));
        assertTrue(GroupFileSources.notAsked(row, AUTHOR));
        assertFalse(GroupFileSources.notAsked(row, OTHER.toLowerCase(Locale.ROOT)));
        assertTrue(GroupFileSources.chunksOpen(row, OTHER));
        assertFalse(GroupFileSources.chunksOpen(row, AUTHOR));
        // Not a holder asked: its BEGIN is not taken whatever it says.
        assertFalse(GroupFileSources.takesBegin(row, HOLDER_1, new byte[0], 0));
        assertFalse(GroupFileSources.takesBegin(row, AUTHOR, new byte[0], 0));

        // Any other row, as before.
        final GroupMessage live = row();
        live.was_synced = false;
        assertFalse(GroupFileSources.notAsked(live, HOLDER_1));
        assertTrue(GroupFileSources.chunksOpen(live, HOLDER_1));
        assertFalse(GroupFileSources.takesBegin(live, OTHER, new byte[0], 0));
    }

    @Test
    public void a_holder_asked_begins_the_file_with_the_name_the_size_and_the_tail_its_author_signed() throws Exception
    {
        final GroupMessage row = row();
        final byte[] begin = signPhoto(row);
        final byte[] fileId = NgcHskStore.fromHex(FILE);
        final byte[] name = utf8(PHOTO_NAME);
        final int chunks = GroupFileHolderServe.chunksOf(row.filesize);
        came(OTHER, true, true);
        came(HOLDER_1, true, false);

        // Not asked yet: not taken.
        assertFalse(GroupFileSources.takesBegin(row, OTHER, begin, begin.length));
        assertEquals(OTHER, pick(row));
        assertTrue(GroupFileSources.takesBegin(row, OTHER, begin, begin.length));
        // Another name, size or tail than its author signed: not.
        final byte[] renamed = begin(fileId, utf8("photo.jpg"), row.filesize, chunks, row.file_sig_ts, PHOTO_TAIL);
        assertFalse(GroupFileSources.takesBegin(row, OTHER, renamed, renamed.length));
        final byte[] longer = begin(fileId, name, row.filesize + 1L, chunks, row.file_sig_ts, PHOTO_TAIL);
        assertFalse(GroupFileSources.takesBegin(row, OTHER, longer, longer.length));
        final byte[] otherTail = begin(fileId, name, row.filesize, chunks, row.file_sig_ts, VIDEO_TAIL);
        assertFalse(GroupFileSources.takesBegin(row, OTHER, otherTail, otherTail.length));
        // A holder not asked, and the author, whose BEGIN is taken as before: not by this rule.
        assertFalse(GroupFileSources.takesBegin(row, HOLDER_1, begin, begin.length));
        assertFalse(GroupFileSources.takesBegin(row, AUTHOR, begin, begin.length));
        // A member whose record did not say it holds the file is no source, and its BEGIN is not taken.
        GroupFileSources.clearForTest();
        came(HOLDER_2, false, true);
        inGroup.remove(AUTHOR);
        assertNull(pick(row));
        assertFalse(GroupFileSources.takesBegin(row, HOLDER_2, begin, begin.length));
    }

    /**
     * KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 32 and 36): the row of a record that came before the ban of its
     * author stays; when its author wrote the file after the ban's time, the row takes none of its bytes: none of its
     * sources is asked, by a tap or when one comes, and no BEGIN of it is taken, from the member asked before the ban
     * came or from its author, nor any chunk.
     */
    @Test
    public void a_file_that_the_groups_moderation_keeps_out_is_asked_of_nobody_and_takes_no_begin_nor_chunk()
            throws Exception
    {
        final GroupMessage row = rowAsItCame();
        final byte[] begin = signPhoto(row);
        came(OTHER, true, true);
        came(HOLDER_1, true, false);
        // Before the ban: the member whose record made the row is asked, and its BEGIN is taken.
        assertEquals(OTHER, pick(row));
        assertTrue(GroupFileSources.takesBegin(row, OTHER, begin, begin.length));

        // The ban of its author, older than the file, comes while that member is asked.
        hold(Entry.ban(key(AUTHOR), shownS(row) - 60L));
        assertFalse("the BEGIN of the member asked before it", GroupFileSources.takesBegin(row, OTHER, begin,
                                                                                            begin.length));
        assertTrue(GroupFileSources.notAsked(row, OTHER));
        assertFalse("nor a chunk", GroupFileSources.chunksOpen(row, OTHER));
        assertFalse("no source", GroupFileSources.hasSource(row, inGroup::contains, NOW_MS));
        assertNull(pick(row));
        assertTrue(GroupFileSources.stopped(row));
        // A tap, or a source that comes: nobody is asked; its author's BEGIN is not taken either.
        GroupFileSources.askedAgain(GROUP, FILE);
        assertNull(pick(row));
        assertTrue(GroupFileSources.notAsked(row, AUTHOR));
        assertFalse(GroupFileSources.takesBegin(row, HOLDER_1, begin, begin.length));
    }

    /**
     * KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 31 to 33 and 36): a file written before the ban of its author, or
     * after the time of a purge of theirs, comes from its sources as before, and one no longer kept out gets them back.
     */
    @Test
    public void a_file_written_before_the_ban_keeps_its_sources_and_one_no_longer_kept_out_gets_them_back()
    {
        final GroupMessage row = rowAsItCame();
        final long t = shownS(row);
        came(OTHER, true, true);
        hold(Entry.ban(key(AUTHOR), t + 60L));
        assertEquals(OTHER, pick(row));
        assertFalse(GroupFileSources.notAsked(row, OTHER));
        assertTrue(GroupFileSources.chunksOpen(row, OTHER));
        hold(Entry.purge(key(AUTHOR), t - 1L));
        assertEquals(OTHER, pick(row));
        // A purge up to its time keeps it out; another member's keeps nothing of it out.
        hold(Entry.purge(key(AUTHOR), t));
        assertNull(pick(row));
        hold(Entry.purge(key(HOLDER_1), t + 60L));
        GroupFileSources.askedAgain(GROUP, FILE);
        assertEquals(OTHER, pick(row));
        // A ban older than the file, then an unban newer than it (rule 33): a tap asks its first source again.
        hold(Entry.ban(key(AUTHOR), t - 60L));
        assertNull(pick(row));
        hold(Entry.unban(key(AUTHOR), t + 120L));
        GroupFileSources.askedAgain(GROUP, FILE);
        assertEquals(OTHER, pick(row));
    }

    @Test
    public void it_is_wired_where_files_are_asked_where_they_begin_and_where_they_come_whole()
    {
        final String transfer = read(JAVA + "NgcGroupFileTransfer.java");
        // Asked: of its source alone, after the budget of its requests and before the members of #126.
        assertInOrder(bare(body(transfer, "static void sendFileResendRequest(final GroupMessage message)")),
                      "if(!NACKS.takeRequest(nackKey,nowMs()))",
                      "if(GroupFileSources.sourced(message)){askSource(groupNum,message,msgId);"
                      + "TrifaToxService.wakeup_tox_thread();return;}",
                      "finalint[]missing=missingChunkIndices(groupNum,msgId);",
                      "HelperGroup.pickChunkedFileUnicastPeerIds(groupNum)");
        final String ask = bare(body(transfer, "private static void askSource("));
        assertInOrder(ask, "finalStringsource=GroupFileSources.pick(message,sourceInGroup(groupId),nowMs());",
                      "if(source==null)", "if(GroupFileSources.otherBytes(message,source))", "restartAssembly(other);",
                      "assemblies.remove(assemblyKey);", "GroupFileSources.bytesDropped(message);",
                      "packets=newbyte[][]{author?buildFileRequestPacket(msgId,0,null,VERSION_V1)"
                      + ":GroupFileHolderRequest.packet(msgId,GroupFileHolderRequest.WHOLE)};",
                      "packets=author?buildListedFileRequestPackets(msgId,missing,VERSION_V1)"
                      + ":GroupFileHolderRequest.packets(msgId,missing);",
                      "sendFileRequestPrivately(groupNum,peerId,packets,message.msg_id_hash);");
        assertFalse(ask.contains("tox_group_send_custom_packet("));
        assertFalse(ask.contains("pickChunkedFileUnicastPeerIds"));
        assertInOrder(bare(body(transfer, "static boolean askNextSource(")), "GroupFileSources.silent(m);",
                      "if(!GroupFileSources.hasSource(m,sourceInGroup(m.group_identifier),nowMs()))",
                      "NACKS.restart(receiveDoneKey(m.group_identifier,m.msg_id_hash));sendFileResendRequest(m);");

        // Begun: a member asked that holds it, under what the author signed; only the source asked; its bytes its.
        assertInOrder(bare(body(transfer, "static void handleIncomingBegin(")),
                      "&&!GroupFileSources.takesBegin(dbMessage,beginFromPubkey,data,Math.min(length,data.length)))",
                      "handleBegin:dropforeign-origin",
                      "if(GroupFileSources.notAsked(dbMessage,beginFromPubkey))",
                      "GroupFileRecordClient.namedByItsBegin(dbMessage,beginFromPubkey,displayFilename,totalSize);",
                      "if(GroupFileSources.otherBytes(dbMessage,beginFromPubkey)){restartAssembly(existingAsm);"
                      + "GroupFileSources.bytesDropped(dbMessage);}assemblies.remove(assemblyKey);",
                      "putAssembly(assemblyKey,asm);GroupFileSources.bytesCome(dbMessage,beginFromPubkey,"
                      + "asm.receivedCount>0);");
        assertTrue(bare(body(transfer, "static void handleIncomingChunk(")).contains(
                "&&GroupFileSources.chunksOpen(dbMessage,peerPubkeyOf(groupNumber,peerId))){asm="
                + "restoreAssemblyFromMessage(groupNumber,groupId,msgId,dbMessage);"));
        assertTrue(bare(body(transfer, "private static IncomingAssembly createAssembly(")).contains(
                "asm.signedSha256=GroupFileSources.sourced(dbMessage)?NgcHskStore.fromHex(dbMessage.file_sha256)"
                + ":null;"));

        // Whole: by the signed hash; bytes with another hash go, and the next source is asked by the watchdog.
        assertTrue(bare(body(transfer, "private static void applyChunk(")).contains(
                "finalbyte[]expected=(hashes!=null)?hashes.file:asm.signedSha256;if(expected!=null){"
                + "checkWholeThenComplete(groupNumber,peerId,assemblyKey,asm,msgIdHex,expected);}"));
        assertInOrder(bare(body(transfer, "private static void checkWholeThenComplete(")),
                      "if(versionOf(asm.totalSize)==VERSION_V1){finalStringfrom=GroupFileSources.wrongBytes("
                      + "asm.groupId,msgIdHex);",
                      "restartAssembly(asm);assemblies.remove(assemblyKey);dropOrphanList(assemblyKey);"
                      + "NACKS.restart(receiveDoneKey(asm.groupId,msgIdHex));"
                      + "HelperGroup.arm_ngc_incoming_file_timeout(asm.groupId,msgIdHex);return;}",
                      "asm.hashMisses++;");
        assertTrue(bare(body(transfer, "private static void completeReceive(")).contains(
                "if(asm.signedSha256!=null){GroupFileHolderServe.checked(asm.groupId,msgIdHex,asm.signedSha256);}"
                + "elseif(versionOf(asm.totalSize)!=VERSION_V2){GroupFileSignature.afterComplete(asm.groupId,"
                + "msgIdHex,asm.outPath);}"));

        // Its sources are its sender here; one silent gives way; a tap and a source that comes ask from the first.
        final String helper = read(JAVA + "HelperGroup.java");
        assertInOrder(bare(body(helper, "static boolean is_group_message_sender_online(")),
                      "if(GroupFileSources.sourced(message)){returnGroupFileSources.hasSource(message,"
                      + "NgcGroupFileTransfer.sourceInGroup(message.group_identifier),System.currentTimeMillis());}",
                      "returnis_group_peer_key_online(message.group_identifier,message.tox_group_peer_pubkey);");
        assertInOrder(bare(body(helper, "static void arm_ngc_incoming_file_timeout(")),
                      "if(NgcGroupFileTransfer.receiveSilentRound(groupId,msgIdHash)){",
                      "if(NgcGroupFileTransfer.askNextSource(m)){arm_ngc_incoming_file_timeout(groupId,msgIdHash);"
                      + "return;}",
                      "mark_ngc_file_transfer_failed(groupId,msgIdHash);");
        assertInOrder(bare(body(helper, "static void mark_ngc_manual_download_requested(")),
                      "NgcGroupFileTransfer.restartReceiveRequests(groupId,msgIdHash);",
                      "GroupFileSources.askedAgain(groupId,msgIdHash);");
        assertTrue(bare(body(helper, "static void retry_pending_incoming_group_files_for_peer(")).contains(
                "for(finalStringfileIdHex:GroupFileSources.filesOf(groupId,peerPubkey)){finalGroupMessagegm="
                + "find_group_message_by_msg_id_hash(groupId,fileIdHex);if(gm!=null){group_file_source_came(gm);}}"));
        assertInOrder(bare(body(helper, "static void group_file_source_came(")),
                      "if(GroupFileSources.stopped(gm)||NgcGroupFileTransfer.hasGivenUpReceive(gm.group_identifier,"
                      + "gm.msg_id_hash)){GroupFileSources.askedAgain(gm.group_identifier,gm.msg_id_hash);"
                      + "NgcGroupFileTransfer.restartReceiveRequests(gm.group_identifier,gm.msg_id_hash);}",
                      "schedule_auto_retry_group_file_download(gm);");

        // Its sources come with the records that say they hold it.
        final String client = bare(read(JAVA + "GroupFileRecordClient.java"));
        assertTrue(client.contains("GroupFileSources.recordCame(groupId,r.fileIdHex,author,senderKey,r.holds(),"
                                   + "came==NAMED,nowMs);if(r.holds()){for(finalGroupMessagerow:here)"
                                   + "{d.sourceCame(row);}}"));
        assertTrue(client.contains("if(proved){GroupFileSources.recordCame(groupId,r.fileIdHex,author,senderKey,"
                                   + "r.holds(),true,nowMs);}"));
        assertTrue(client.contains("publicvoidsourceCame(finalGroupMessagerow){"
                                   + "HelperGroup.group_file_source_came(row);}"));
    }

    // =============================================================================================

    /** A case of the sources: the defaults of source_case in ngc_histsync_vectors.py. */
    private static final class Case
    {
        boolean signed = true;
        String relayer = "relayer";
        boolean relayerHolds = true;
        List<String> holders = list("holder-1");
        List<String> inGroup = list("author", "relayer", "holder-1");
        List<String> wrong = list();
        List<String> silent = list();
        String current = null;
    }

    private static void assertSources(final String name, final Case c, final String... want)
    {
        final List<String> order = GroupFileSources.order(c.signed, "author", c.relayer, c.relayerHolds, c.holders);
        final List<String> got = new ArrayList<>();
        for (final String member : GroupFileSources.sources(order, c.inGroup::contains, c.wrong, c.silent,
                                                            c.current))
        {
            got.add(member + ("author".equals(member) ? " 01 14" : " 02 54"));
        }
        assertEquals(name, Arrays.asList(want), got);
    }

    private static List<String> list(final String... members)
    {
        return new ArrayList<>(Arrays.asList(members));
    }

    private String pick(final GroupMessage row)
    {
        return GroupFileSources.pick(row, inGroup::contains, NOW_MS);
    }

    /**
     * Signs the row as its author's photo, under a key of the author's that this device knows (rule 1), and returns the
     * BEGIN of v1 a member that holds the file sends of it (rule 7).
     */
    private static byte[] signPhoto(final GroupMessage row) throws Exception
    {
        final KeyPair author = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        GroupFileSignature.useForTest(null, new GroupFileSignature.Keys()
        {
            @Override
            public String ours(final String groupId)
            {
                return null;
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
                return (GROUP.equalsIgnoreCase(groupId) && AUTHOR.equalsIgnoreCase(memberKey)) ? raw(author) : null;
            }

            @Override
            public boolean verifies(final byte[] preimage, final byte[] sig, final byte[] hskPub)
            {
                return jdkVerify(hskPub, preimage, sig);
            }
        }, null, null);
        final byte[] fileId = NgcHskStore.fromHex(FILE);
        final byte[] name = utf8(PHOTO_NAME);
        final byte[] sha = sha256(utf8("the bytes of the photo"));
        row.file_sha256 = hex(sha).toUpperCase(Locale.ROOT);
        row.file_tail_sha256 = hex(sha256(PHOTO_TAIL)).toUpperCase(Locale.ROOT);
        row.file_sig = hex(jdkSign(author, GroupFileSignature.preimage(NgcHskStore.fromHex(GROUP),
                                                                       NgcHskStore.fromHex(AUTHOR), fileId,
                                                                       row.file_sig_ts, row.filesize, sha, name,
                                                                       PHOTO_TAIL))).toUpperCase(Locale.ROOT);
        return begin(fileId, name, row.filesize, GroupFileHolderServe.chunksOf(row.filesize), row.file_sig_ts,
                     PHOTO_TAIL);
    }

    /** These entries of the group's moderation held and no other, as after a restart of the app. */
    private static void hold(final Entry... entries)
    {
        GroupModerationAdmitsTest.hold(new GroupModerationTest.World(), GROUP, entries);
    }

    private static byte[] key(final String hex)
    {
        return GroupContactPackets.fromHex(hex, GroupModerationRules.KEY_SIZE);
    }

    /** The row as a record makes it: dated by the time its author signed, a second before it came. */
    private static GroupMessage rowAsItCame()
    {
        final GroupMessage m = row();
        m.sent_timestamp = m.file_sig_ts * 1000L;
        m.rcvd_timestamp = m.sent_timestamp + 1000L;
        return m;
    }

    /** The row's time as the chat shows it, in seconds. */
    private static long shownS(final GroupMessage row)
    {
        return MessageClock.shownMs(row) / 1000L;
    }

    /** The BEGIN of v1 a member sends of the file, with the tail after it, as a holder sends it (rule 7). */
    private static byte[] begin(final byte[] fileId, final byte[] name, final long size, final int chunks,
                                final long created, final byte[] tail)
    {
        final byte[] head = NgcGroupFileTransfer.beginOfV1(fileId, name, size, chunks, created);
        final byte[] out = Arrays.copyOf(head, head.length + tail.length);
        System.arraycopy(tail, 0, out, head.length, tail.length);
        return out;
    }

    private static void came(final String member, final boolean holds, final boolean madeOrNamed)
    {
        GroupFileSources.recordCame(GROUP, FILE, AUTHOR, member, holds, madeOrNamed, NOW_MS);
    }

    /** A member's row of the history of a file of v1 that keeps its author's signature, its bytes not here. */
    private static GroupMessage row()
    {
        final GroupMessage m = new GroupMessage();
        m.direction = 0;
        m.was_synced = true;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        m.group_identifier = GROUP.toLowerCase(Locale.ROOT);
        m.msg_id_hash = FILE;
        m.tox_group_peer_pubkey = AUTHOR;
        m.tox_group_peer_pubkey_syncer_01 = OTHER;
        m.filesize = 400_000L;
        m.file_sig_ts = NOW_MS / 1000L - 60L;
        m.file_sha256 = "11".repeat(32);
        m.file_sig = "22".repeat(64);
        m.file_tail_sha256 = "33".repeat(32);
        return m;
    }
}
