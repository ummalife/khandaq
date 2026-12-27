package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.trifa.GroupModerationRules.Entry;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.annotation.Config;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 32 and 36, section 7): from the moment an entry is taken, a row that
 * the group's moderation keeps out takes no byte of its file, its transfer under way too: the transfer stops as on
 * Cancel, and what came of it goes, as rule 30 says of a deletion. So does a file that a member sent live, under way
 * when their ban is taken, whenever it began. A row of the history of a member banned since its file was written still
 * takes the bytes its holders send. Through the paths as they are (NgcGroupFileTransfer, HelperGroup), with toxcore the
 * stand-in GroupRelayedHistoryTest.Tox and the app's database in memory.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupRelayedHistoryTest.Tox.class})
public class GroupModerationTransferTest
{
    /** The member banned in these tests. */
    private static final long AUTHOR = 5L;
    /** A member that sends files of its own and holds those of others. */
    private static final long HOLDER = 7L;
    private static final String AUTHOR_KEY = keyOf("A1");
    private static final String HOLDER_KEY = keyOf("C3");
    /** A member who sends nothing here. */
    private static final String OTHER_KEY = keyOf("F6");
    /** A file of v1 of 2 MB, a few chunks of it here. */
    private static final long SIZE = 2_000_000L;
    private static final int HERE = 4;

    /** The caches of the receive path are per group: every test has a group of its own. */
    private static final AtomicInteger GROUPS = new AtomicInteger();

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private InMemoryOrma db;
    private String group;
    /** Half an hour ago, in seconds: the time of the files. */
    private long ts;
    private int appDownloadMode;
    private final List<String> ids = new ArrayList<>();

    @Before
    public void setUp()
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        appDownloadMode = MainActivity.PREF__attachment_download_mode;
        final int n = GROUPS.incrementAndGet();
        final byte[] chatId = new byte[32];
        java.util.Arrays.fill(chatId, (byte) 0x3B);
        chatId[31] = (byte) n;
        GroupRelayedHistoryTest.Tox.reset(300L + n, chatId);
        GroupRelayedHistoryTest.Tox.member(AUTHOR, AUTHOR_KEY, "Author");
        GroupRelayedHistoryTest.Tox.member(HOLDER, HOLDER_KEY, "Holder");
        final String id = HelperGroup.tox_group_by_groupnum__wrapper(GroupRelayedHistoryTest.Tox.group);
        assertNotNull(id);
        group = id.toLowerCase(Locale.ROOT);
        ts = System.currentTimeMillis() / 1000L - 1800L;
    }

    @After
    public void tearDown() throws Exception
    {
        for (final String id : ids)
        {
            assemblies().remove(GroupRelayedHistoryTest.Tox.group + ":" + id);
            HelperGroup.disarm_ngc_incoming_file_timeout(group, id);
            HelperGroup.clear_ngc_incoming_stopped(group, id);
            HelperGroup.clear_ngc_manual_download_requested(group, id);
            HelperGroup.clear_ngc_file_transfer_failed(group, id);
            HelperGroup.clear_ngc_file_transfer_progress(group, id);
        }
        GroupModeration.use(null);
        MainActivity.PREF__attachment_download_mode = appDownloadMode;
        TrifaToxService.orma = null;
        GroupRelayedHistoryTest.Tox.reset(-1L, new byte[32]);
    }

    /**
     * A member's file comes live while their ban is taken, as the app takes it (GroupModeration.AppPlatform): its
     * transfer stops at once and what came of it goes, though it began before the ban. Another member's file goes on.
     */
    @Test
    public void a_members_file_under_way_stops_when_their_ban_is_taken_and_what_came_of_it_goes() throws Exception
    {
        final GroupMessage theirs = file(AUTHOR_KEY, false, ts);
        final NgcGroupFileTransfer.IncomingAssembly theirAsm = comes(theirs, AUTHOR, AUTHOR_KEY);
        final GroupMessage other = file(HOLDER_KEY, false, ts);
        final NgcGroupFileTransfer.IncomingAssembly otherAsm = comes(other, HOLDER, HOLDER_KEY);

        hold(Entry.ban(key(AUTHOR_KEY), ts + 60L));
        banTaken(AUTHOR_KEY);
        assertStopped(theirs, theirAsm);
        assertTrue("another member's file goes on", underWay(otherAsm));
        assertFalse(HelperGroup.is_ngc_incoming_stopped(group, other.msg_id_hash));
    }

    /**
     * A row of the history of the banned member: one whose file they wrote after the ban's time (rule 36) stops while
     * its holder sends it; one written before goes on from its holder.
     */
    @Test
    public void a_row_of_the_history_a_late_ban_keeps_out_stops_and_one_written_before_the_ban_goes_on()
            throws Exception
    {
        final GroupMessage after = file(AUTHOR_KEY, true, ts + 120L);
        final NgcGroupFileTransfer.IncomingAssembly afterAsm = comes(after, HOLDER, HOLDER_KEY);
        final GroupMessage before = file(AUTHOR_KEY, true, ts - 120L);
        final NgcGroupFileTransfer.IncomingAssembly beforeAsm = comes(before, HOLDER, HOLDER_KEY);

        hold(Entry.ban(key(AUTHOR_KEY), ts));
        banTaken(AUTHOR_KEY);
        assertStopped(after, afterAsm);
        assertTrue("written before the ban: its holders send it", underWay(beforeAsm));
    }

    /**
     * A file under way with no row yet goes by the member that sends it, as at its end; the files of a member no longer
     * banned (rule 33) go on when another member's ban is taken.
     */
    @Test
    public void a_file_with_no_row_yet_stops_by_the_member_that_sends_it_and_an_unban_stops_nothing()
            throws Exception
    {
        final NgcGroupFileTransfer.IncomingAssembly theirs = comes(newId(), AUTHOR, AUTHOR_KEY);
        final NgcGroupFileTransfer.IncomingAssembly other = comes(newId(), HOLDER, HOLDER_KEY);
        hold(Entry.ban(key(AUTHOR_KEY), ts));
        banTaken(AUTHOR_KEY);
        assertFalse("its assembly goes", assemblies().containsKey(assemblyKey(id(theirs))));
        assertFalse("what came of it goes", new File(theirs.outPath).exists());
        assertTrue(underWay(other));

        final GroupMessage live = file(AUTHOR_KEY, false, ts + 120L);
        final NgcGroupFileTransfer.IncomingAssembly liveAsm = comes(live, AUTHOR, AUTHOR_KEY);
        hold(Entry.unban(key(AUTHOR_KEY), ts + 60L), Entry.ban(key(OTHER_KEY), ts + 90L));
        banTaken(OTHER_KEY);
        assertTrue(underWay(liveAsm));
        assertTrue(underWay(other));
    }

    /**
     * The last chunk of a file whose row takes no more of its bytes, by a ban taken while they came: the file is not
     * complete here, its copy goes and it stops. Another member's file completes into its row.
     */
    @Test
    public void the_end_of_a_file_whose_row_takes_no_more_bytes_keeps_nothing_of_it() throws Exception
    {
        final GroupMessage theirs = file(AUTHOR_KEY, false, ts);
        final NgcGroupFileTransfer.IncomingAssembly theirAsm = whole(comes(theirs, AUTHOR, AUTHOR_KEY));
        final GroupMessage other = file(HOLDER_KEY, false, ts);
        final NgcGroupFileTransfer.IncomingAssembly otherAsm = whole(comes(other, HOLDER, HOLDER_KEY));
        hold(Entry.ban(key(AUTHOR_KEY), ts + 60L));

        complete(theirAsm, AUTHOR);
        assertFalse(NgcGroupFileTransfer.isReceiveAlreadyComplete(group, theirs.msg_id_hash));
        assertStopped(theirs, theirAsm);
        assertNotEquals("the row took no copy", theirAsm.outPath, stored(theirs).filename_fullpath);

        complete(otherAsm, HOLDER);
        assertTrue(NgcGroupFileTransfer.isReceiveAlreadyComplete(group, other.msg_id_hash));
        assertTrue(new File(otherAsm.outPath).exists());
        assertEquals(otherAsm.outPath, stored(other).filename_fullpath);
    }

    /**
     * A chunk of the banned member's file, which a tap asked for, finds no assembly: it opens none, what came of the
     * file before goes, and its chunks are dropped from then on, as on Cancel.
     */
    @Test
    public void a_chunk_of_a_row_that_takes_no_more_bytes_opens_nothing_and_what_came_goes() throws Exception
    {
        final GroupMessage theirs = file(AUTHOR_KEY, false, ts);
        final File part = folder.newFile();
        Files.write(part.toPath(), new byte[HERE * NgcGroupFileTransfer.CHUNK_PAYLOAD_MAX]);
        theirs.filename_fullpath = part.getAbsolutePath();
        db.updateGroupMessage().idEq(theirs.id).filename_fullpath(theirs.filename_fullpath).execute();
        HelperGroup.mark_ngc_manual_download_requested(group, theirs.msg_id_hash);
        hold(Entry.ban(key(AUTHOR_KEY), ts + 60L));

        final byte[] payload = new byte[NgcGroupFileTransfer.CHUNK_PAYLOAD_MAX];
        final byte[] chunk = NgcGroupFileTransfer.buildChunkPacket(HelperGeneric.hex_to_bytes(theirs.msg_id_hash),
                                                                   HERE, payload, payload.length,
                                                                   NgcGroupFileTransfer.VERSION_V1);
        try
        {
            NgcGroupFileTransfer.handleIncomingChunk(GroupRelayedHistoryTest.Tox.group, AUTHOR, chunk, chunk.length);
        }
        catch (UnsatisfiedLinkError opened)
        {
            // An assembly that opens names its file in the app's file store, which is not loaded on the JVM.
            throw new AssertionError("the chunk opens an assembly of the file", opened);
        }
        assertFalse("no assembly", assemblies().containsKey(assemblyKey(theirs.msg_id_hash)));
        assertTrue(HelperGroup.is_ngc_incoming_stopped(group, theirs.msg_id_hash));
        assertFalse("what came of it goes", part.exists());
    }

    // ---- helpers ----

    /** The ban of a member came to hold here, as the app takes it (GroupModeration.AppPlatform). */
    private void banTaken(final String memberKey)
    {
        new GroupModeration.AppPlatform().banHeld(group, memberKey.toLowerCase(Locale.ROOT));
    }

    /** These entries of the group's moderation held and no other, as after a restart of the app. */
    private void hold(final Entry... entries)
    {
        GroupModerationAdmitsTest.hold(new GroupModerationTest.World(), group, entries);
    }

    /** A member's file as a row of the group keeps it: live, its BEGIN came to the group, or of the history. */
    private GroupMessage file(final String authorKey, final boolean history, final long sentS)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = group;
        m.msg_id_hash = newId();
        m.direction = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        m.file_name = "lecture.mp4";
        m.text = m.file_name;
        m.filesize = SIZE;
        m.tox_group_peer_pubkey = authorKey;
        m.was_synced = history;
        m.sent_timestamp = sentS * 1000L;
        m.rcvd_timestamp = m.sent_timestamp + 1000L;
        m.id = db.insertIntoGroupMessage(m);
        return m;
    }

    private String newId()
    {
        final String id = (UUID.randomUUID().toString() + UUID.randomUUID().toString()).replace("-", "")
                                                                                     .toUpperCase(Locale.ROOT);
        ids.add(id);
        return id;
    }

    private NgcGroupFileTransfer.IncomingAssembly comes(final GroupMessage row, final long peer, final String senderKey)
            throws Exception
    {
        return comes(row.msg_id_hash, peer, senderKey);
    }

    /** Its file comes from a member: an assembly, a few of its chunks in its part here. */
    private NgcGroupFileTransfer.IncomingAssembly comes(final String id, final long peer, final String senderKey)
            throws Exception
    {
        final File part = folder.newFile();
        Files.write(part.toPath(), new byte[HERE * NgcGroupFileTransfer.CHUNK_PAYLOAD_MAX]);
        final NgcGroupFileTransfer.IncomingAssembly asm = new NgcGroupFileTransfer.IncomingAssembly();
        asm.displayFilename = "lecture.mp4";
        asm.filename = asm.displayFilename;
        asm.totalSize = SIZE;
        asm.totalChunks = (int) LargeFileRules.chunks(SIZE);
        asm.chunkPayload = NgcGroupFileTransfer.CHUNK_PAYLOAD_MAX;
        asm.outPath = part.getAbsolutePath();
        asm.received = new boolean[asm.totalChunks];
        for (int i = 0; i < HERE; i++)
        {
            asm.received[i] = true;
        }
        asm.receivedCount = HERE;
        asm.bytesReceived = (long) HERE * NgcGroupFileTransfer.CHUNK_PAYLOAD_MAX;
        asm.msgId = HelperGeneric.hex_to_bytes(id);
        asm.groupId = group;
        asm.groupNumber = GroupRelayedHistoryTest.Tox.group;
        asm.peerId = peer;
        asm.senderPubkey = senderKey;
        asm.lastChunkTs = System.currentTimeMillis();
        asm.createdTs = asm.lastChunkTs - 1000L;
        assemblies().put(assemblyKey(id), asm);
        return asm;
    }

    /** All its chunks came. */
    private static NgcGroupFileTransfer.IncomingAssembly whole(final NgcGroupFileTransfer.IncomingAssembly asm)
    {
        java.util.Arrays.fill(asm.received, true);
        asm.receivedCount = asm.totalChunks;
        asm.bytesReceived = asm.totalSize;
        return asm;
    }

    /** The end of a file with all its chunks (NgcGroupFileTransfer.completeReceive), as its last chunk reaches it. */
    private static void complete(final NgcGroupFileTransfer.IncomingAssembly asm, final long peer) throws Exception
    {
        final Method m = NgcGroupFileTransfer.class.getDeclaredMethod("completeReceive", long.class, long.class,
                                                                       String.class,
                                                                       NgcGroupFileTransfer.IncomingAssembly.class,
                                                                       String.class);
        m.setAccessible(true);
        m.invoke(null, asm.groupNumber, peer, assemblyKey(id(asm)), asm, id(asm));
    }

    /** Its assembly is the one that receives it, and its part is here. */
    private static boolean underWay(final NgcGroupFileTransfer.IncomingAssembly asm) throws Exception
    {
        return assemblies().get(assemblyKey(id(asm))) == asm && new File(asm.outPath).exists();
    }

    private static String id(final NgcGroupFileTransfer.IncomingAssembly asm)
    {
        return HelperGeneric.bytes_to_hex(asm.msgId).toUpperCase(Locale.ROOT);
    }

    /** It stopped as on Cancel: no assembly, no part, nothing asked or written until a tap asks for it again. */
    private void assertStopped(final GroupMessage row, final NgcGroupFileTransfer.IncomingAssembly asm)
            throws Exception
    {
        assertFalse("its assembly goes", assemblies().containsKey(assemblyKey(row.msg_id_hash)));
        assertFalse("what came of it goes", new File(asm.outPath).exists());
        assertTrue("it says it stopped", HelperGroup.is_ngc_incoming_stopped(group, row.msg_id_hash));
        assertFalse(HelperGroup.ngc_incoming_download_allowed(stored(row)));
    }

    private GroupMessage stored(final GroupMessage row)
    {
        for (final GroupMessage m : db.groupMessages.all())
        {
            if (m.id == row.id)
            {
                return m;
            }
        }
        throw new AssertionError("no row " + row.id);
    }

    private static String assemblyKey(final String id)
    {
        return GroupRelayedHistoryTest.Tox.group + ":" + id.toUpperCase(Locale.ROOT);
    }

    /** A member's key as an entry names it. */
    private static byte[] key(final String hex)
    {
        return GroupContactPackets.fromHex(hex, GroupModerationRules.KEY_SIZE);
    }

    /** A member's key: the two hex digits 32 times. */
    private static String keyOf(final String twoHex)
    {
        final StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 32; i++)
        {
            sb.append(twoHex);
        }
        return sb.toString();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, NgcGroupFileTransfer.IncomingAssembly> assemblies() throws Exception
    {
        final Field field = NgcGroupFileTransfer.class.getDeclaredField("assemblies");
        field.setAccessible(true);
        return (Map<String, NgcGroupFileTransfer.IncomingAssembly>) field.get(null);
    }
}
