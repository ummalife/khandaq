package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;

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
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (PARITY MED-18, inbox #106): a member's file that the person stops (Decline or Cancel,
 * HelperGroup.stop_ngc_incoming_file) while a packet of it is on its way stays stopped. Its packets come on the
 * thread of toxcore and the stop on the main one, so a packet can pass the check of the stop before the stop and go on
 * after it: what it opens or writes then goes as the stop left it, and the file does not complete into its row. The
 * end of a file runs here through the path as it is, with toxcore the stand-in GroupRelayedHistoryTest.Tox and the
 * app's database in memory. A BEGIN and a chunk open and write the file in the app's file store, which is not loaded
 * on the JVM: where they read the stop is held against the source. The receive watchdog after a stop:
 * GroupFileSenderAwayTest.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupRelayedHistoryTest.Tox.class})
public class GroupFileStoppedAsItComesTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    /** The member whose file the person stops. */
    private static final long SENDER = 5L;
    /** A member whose file goes on. */
    private static final long OTHER = 7L;
    private static final String SENDER_KEY = keyOf("A5");
    private static final String OTHER_KEY = keyOf("C7");
    /** A file of v1 of 2 MB, a few chunks of it here. */
    private static final long SIZE = 2_000_000L;
    private static final int HERE = 4;

    /** The caches of the receive path are per group: every test has a group of its own. */
    private static final AtomicInteger GROUPS = new AtomicInteger();

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private InMemoryOrma db;
    private String group;
    private final List<String> ids = new ArrayList<>();

    @Before
    public void setUp()
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        GroupModeration.use(null);
        final int n = GROUPS.incrementAndGet();
        final byte[] chatId = new byte[32];
        Arrays.fill(chatId, (byte) 0x5C);
        chatId[31] = (byte) n;
        GroupRelayedHistoryTest.Tox.reset(600L + n, chatId);
        GroupRelayedHistoryTest.Tox.member(SENDER, SENDER_KEY, "Sender");
        GroupRelayedHistoryTest.Tox.member(OTHER, OTHER_KEY, "Other");
        final String id = HelperGroup.tox_group_by_groupnum__wrapper(GroupRelayedHistoryTest.Tox.group);
        assertNotNull(id);
        group = id.toLowerCase(Locale.ROOT);
    }

    @After
    public void tearDown() throws Exception
    {
        for (final String id : ids)
        {
            assemblies().remove(assemblyKey(id));
            HelperGroup.disarm_ngc_incoming_file_timeout(group, id);
            HelperGroup.clear_ngc_incoming_stopped(group, id);
            HelperGroup.clear_ngc_manual_download_requested(group, id);
            HelperGroup.clear_ngc_file_transfer_failed(group, id);
            HelperGroup.clear_ngc_file_transfer_progress(group, id);
        }
        GroupModeration.use(null);
        TrifaToxService.orma = null;
        GroupRelayedHistoryTest.Tox.reset(-1L, new byte[32]);
    }

    /**
     * The end of a file stopped as its last bytes came: after its last chunk, or after the check of its whole file,
     * which reads it on a thread of its own for as long as that takes. It is not complete here, its row takes no copy
     * and still says it stopped, and the bytes left at its place go. Another member's file completes into its row.
     */
    @Test
    public void the_end_of_a_file_stopped_as_its_last_bytes_came_keeps_nothing_of_it() throws Exception
    {
        final GroupMessage theirs = file(SENDER_KEY);
        final NgcGroupFileTransfer.IncomingAssembly asm = whole(comes(theirs, SENDER, SENDER_KEY));
        final GroupMessage other = file(OTHER_KEY);
        final NgcGroupFileTransfer.IncomingAssembly otherAsm = whole(comes(other, OTHER, OTHER_KEY));

        HelperGroup.stop_ngc_incoming_file(stored(theirs));
        // Its bytes at its place again, as its last chunk wrote them after the stop took what came of it.
        Files.write(new File(asm.outPath).toPath(), new byte[HERE * NgcGroupFileTransfer.CHUNK_PAYLOAD_MAX]);

        complete(asm, SENDER);
        assertFalse("the file the person stopped came",
                    NgcGroupFileTransfer.isReceiveAlreadyComplete(group, theirs.msg_id_hash));
        assertNotEquals("its row took the copy", asm.outPath, stored(theirs).filename_fullpath);
        assertFalse("its bytes stay at its place", new File(asm.outPath).exists());
        assertFalse(assemblies().containsKey(assemblyKey(theirs.msg_id_hash)));
        assertTrue(HelperGroup.is_ngc_incoming_stopped(group, theirs.msg_id_hash));
        assertTrue("its entry says it stopped", HelperGroup.is_ngc_file_transfer_failed(group, theirs.msg_id_hash));

        complete(otherAsm, OTHER);
        assertTrue(NgcGroupFileTransfer.isReceiveAlreadyComplete(group, other.msg_id_hash));
        assertTrue(new File(otherAsm.outPath).exists());
        assertEquals(otherAsm.outPath, stored(other).filename_fullpath);
    }

    /**
     * A BEGIN that passed the check of the stop (the downloads setting) before the person stopped the file opens
     * nothing of it after the stop: the stop is read again once the BEGIN takes its row, and once its assembly is in,
     * so that what it opened goes before its row is drawn, its progress kept or its watchdog armed.
     */
    @Test
    public void a_begin_taken_in_as_the_stop_came_opens_nothing_of_the_file()
    {
        assertInOrder(bare(body(read(JAVA + "NgcGroupFileTransfer.java"), "static void handleIncomingBegin(")),
                      "if(!beginTakes(dbMessage)){return;}",
                      "if(HelperGroup.is_ngc_incoming_stopped(groupId,msgIdHex)){return;}",
                      "finalIncomingAssemblyasm=createAssembly(",
                      "putAssembly(assemblyKey,asm);GroupFileSources.bytesCome(dbMessage,beginFromPubkey,"
                      + "asm.receivedCount>0);if(stoppedMeanwhile(groupId,msgIdHex,asm.outPath)){return;}",
                      "record_ngc_transfer_started(groupId,msgIdHex);",
                      "HelperGroup.update_incoming_group_file_metadata(dbMessage,asm);",
                      "HelperGroup.arm_ngc_incoming_file_timeout(groupId,msgIdHex);");
    }

    /**
     * A chunk that came as the stop came leaves nothing of the file: the row of the history that opens its assembly
     * reads the stop once the assembly is in, before it arms its watchdog, and a chunk reads it once it is written,
     * before its progress, its watchdog and the end of the file.
     */
    @Test
    public void a_chunk_taken_in_as_the_stop_came_leaves_nothing_of_the_file()
    {
        final String transfer = read(JAVA + "NgcGroupFileTransfer.java");
        assertInOrder(bare(body(transfer, "static void handleIncomingChunk(")),
                      "asm=restoreAssemblyFromMessage(groupNumber,groupId,msgId,dbMessage);",
                      "assemblies.put(assemblyKey,asm);if(stoppedMeanwhile(groupId,msgIdHex,asm.outPath)){return;}"
                      + "HelperGroup.arm_ngc_incoming_file_timeout(groupId,msgIdHex);");
        assertInOrder(bare(body(transfer, "private static void applyChunk(")),
                      "writeChunk(asm,offset,chunkSize,chunkData);",
                      "if(stoppedMeanwhile(asm.groupId,msgIdHex,asm.outPath)){return;}",
                      "NACKS.progress(receiveDoneKey(asm.groupId,msgIdHex),nowMs());",
                      "HelperGroup.arm_ngc_incoming_file_timeout(asm.groupId,msgIdHex);",
                      "completeReceive(groupNumber,peerId,assemblyKey,asm,msgIdHex);");
    }

    // ---- helpers ----

    /** A member's file as a row of the group keeps it, its BEGIN come. */
    private GroupMessage file(final String senderKey)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = group;
        m.msg_id_hash = newId();
        m.direction = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        m.file_name = "lecture.mp4";
        m.text = m.file_name;
        m.filesize = SIZE;
        m.tox_group_peer_pubkey = senderKey;
        m.sent_timestamp = System.currentTimeMillis() - 1_800_000L;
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

    /** Its file comes from a member: an assembly, a few of its chunks in its part here. */
    private NgcGroupFileTransfer.IncomingAssembly comes(final GroupMessage row, final long peer,
                                                        final String senderKey) throws Exception
    {
        final File part = folder.newFile();
        Files.write(part.toPath(), new byte[HERE * NgcGroupFileTransfer.CHUNK_PAYLOAD_MAX]);
        final NgcGroupFileTransfer.IncomingAssembly asm = new NgcGroupFileTransfer.IncomingAssembly();
        asm.displayFilename = row.file_name;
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
        asm.msgId = HelperGeneric.hex_to_bytes(row.msg_id_hash);
        asm.groupId = group;
        asm.groupNumber = GroupRelayedHistoryTest.Tox.group;
        asm.peerId = peer;
        asm.senderPubkey = senderKey;
        asm.lastChunkTs = System.currentTimeMillis();
        asm.createdTs = asm.lastChunkTs - 1000L;
        assemblies().put(assemblyKey(row.msg_id_hash), asm);
        return asm;
    }

    /** All its chunks came. */
    private static NgcGroupFileTransfer.IncomingAssembly whole(final NgcGroupFileTransfer.IncomingAssembly asm)
    {
        Arrays.fill(asm.received, true);
        asm.receivedCount = asm.totalChunks;
        asm.bytesReceived = asm.totalSize;
        return asm;
    }

    /** The end of a file with all its chunks (NgcGroupFileTransfer.completeReceive). */
    private static void complete(final NgcGroupFileTransfer.IncomingAssembly asm, final long peer) throws Exception
    {
        final Method m = NgcGroupFileTransfer.class.getDeclaredMethod("completeReceive", long.class, long.class,
                                                                       String.class,
                                                                       NgcGroupFileTransfer.IncomingAssembly.class,
                                                                       String.class);
        m.setAccessible(true);
        final String id = HelperGeneric.bytes_to_hex(asm.msgId).toUpperCase(Locale.ROOT);
        m.invoke(null, asm.groupNumber, peer, assemblyKey(id), asm, id);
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
