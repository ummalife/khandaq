package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 14, docs/LARGE-FILES.md sections 3 and 8): this build takes a group file over 200 MiB as the v2 offer
 * and, since 0.2.112 (MED-16), sends one too: every client takes v2 since release 0.2.102
 * (LargeFileRules.GROUP_V2_SEND, a constant of the build, on).
 *
 * <p>With the switch on a group file goes up to 2 GiB: as v1 up to 200 MiB, which every member takes, as v2 above it,
 * and is refused over 2 GiB. With it off (groupSendCap(false)) no BEGIN 02 goes and a group file stays at 200 MiB. The
 * packets a sender builds for a file of 300 MB and of 2 GiB are what a receiver reads, both ways: the BEGIN and a
 * chunk from the sender, a request from the receiver. The BEGIN is built as a send builds it, its hashes kept in
 * g_opts, here in memory; what calls toxcore is read from the sources (comments left out).
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34)
public class GroupFileV2SwitchTest
{
    private static final long MIB = 1024L * 1024L;
    private static final long GIB = 1024L * MIB;
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String GROUP = "a1b2c3d4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5c6d7e8f90";
    private static final byte[] MSG_ID = new byte[32];
    private static final byte[] FILE_HASH = new byte[32];
    private static final String NOTICE = "⁨clip.mp4⁩ (1.2 GB): update Khandaq to get this file.";
    private static final long[] SIZES = {1L, 36_952L, 36_953L, 200L * MIB - 1L, 200L * MIB, 200L * MIB + 1L,
                                         300_000_000L, 500_000_000L, GIB, 2L * GIB, 2L * GIB + 1L};

    static
    {
        for (int i = 0; i < 32; i++)
        {
            MSG_ID[i] = (byte) (0x40 + i);
            FILE_HASH[i] = (byte) (0xC0 - 3 * i);
        }
    }

    private InMemoryOrma db;

    @Before
    public void setUp()
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        // What the copy of the picked file keeps (GroupOutgoingCopy): the hash of the file, no notice yet.
        GroupFileHashes.put(GroupFileHashes.G_OPTS, GROUP, GroupFileHashes.hex(MSG_ID),
                            new GroupFileHashes.Pair(FILE_HASH, LargeFileOffer.NO_NOTICE));
    }

    @After
    public void tearDown()
    {
        TrifaToxService.orma = null;
    }

    @Test
    public void with_v2_sending_on_a_group_file_goes_up_to_2_gib_as_v1_up_to_200_mib_and_as_v2_above()
    {
        assertTrue("on since 0.2.112 (MED-16): every client takes v2 since 0.2.102", LargeFileRules.GROUP_V2_SEND);
        assertEquals(2L * GIB, LargeFileRules.GROUP_SEND_CAP_BYTES);
        assertEquals(LargeFileRules.groupSendCap(LargeFileRules.GROUP_V2_SEND), LargeFileRules.GROUP_SEND_CAP_BYTES);
        assertEquals(2L * GIB, TRIFAGlobals.FT_OUTGOING_FILESIZE_NGC_MAX_TOTAL);
        assertEquals(2L * GIB, OutgoingFileLimit.capBytes(true));
        // The words of a group's refusal and of its hint say the one cap (MED-14): 2 GB.
        assertEquals(2_000_000_000L, AirByteSize.GROUP_LIMIT_BYTES);
        // The videos of the report go to a group too; over 2 GiB a file is refused at once, named.
        assertFalse(OutgoingFileLimit.tooLarge(300_000_000L, true));
        assertFalse(OutgoingFileLimit.tooLarge(500_000_000L, true));
        assertFalse(OutgoingFileLimit.tooLarge(2L * GIB, true));
        assertTrue(OutgoingFileLimit.tooLarge(2L * GIB + 1L, true));

        for (final long size : SIZES)
        {
            final byte version = NgcGroupFileTransfer.sendVersionOf(size, LargeFileRules.GROUP_V2_SEND);
            final byte[] begin = NgcGroupFileTransfer.beginPacketFor(message(), MSG_ID, size, chunks(size), version,
                                                                     NOTICE, true);
            if (size <= 200L * MIB)
            {
                assertEquals("size " + size, NgcGroupFileTransfer.VERSION_V1, version);
                assertNotNull("size " + size, begin);
                assertEquals("size " + size, NgcGroupFileTransfer.VERSION_V1, begin[6]);
                assertEquals(NgcGroupFileTransfer.PKT_FILE_BEGIN, begin[7]);
            }
            else if (size <= 2L * GIB)
            {
                assertEquals("size " + size, NgcGroupFileTransfer.VERSION_V2, version);
                assertNotNull("size " + size, begin);
                assertEquals("size " + size, NgcGroupFileTransfer.VERSION_V2, begin[6]);
                assertEquals(LargeFileRules.BEGIN_V2_LENGTH, begin.length);
            }
            else
            {
                assertEquals("size " + size, 0, version);
                assertNull("size " + size, begin);
            }
            // With the switch off, as before 0.2.112 and on the desktop until its next release: nothing over 200 MiB.
            final byte off = NgcGroupFileTransfer.sendVersionOf(size, false);
            assertEquals("size " + size, size <= 200L * MIB ? NgcGroupFileTransfer.VERSION_V1 : 0, off);
        }
        // Nor does a version its size does not ask for give a BEGIN.
        assertNull(NgcGroupFileTransfer.beginPacketFor(message(), MSG_ID, 200L * MIB + 1L, chunks(200L * MIB + 1L),
                                                       NgcGroupFileTransfer.VERSION_V1, NOTICE, true));
        assertNull(NgcGroupFileTransfer.beginPacketFor(message(), MSG_ID, 200L * MIB, chunks(200L * MIB),
                                                       NgcGroupFileTransfer.VERSION_V2, NOTICE, true));
    }

    @Test
    public void the_desktop_keeps_its_switch_off_until_its_own_next_release() throws IOException
    {
        // docs/LARGE-FILES.md section 8 (MED-16): the phones send v2 from 0.2.112 and 1.4.42, the desktop from its own
        // next release. Gradle runs these tests from the module, three folders under the root of the repository.
        final File header = new File("../../../khandaq-desktop/src/model/air/airlargefiles.h");
        assertTrue(header.getAbsolutePath(), header.isFile());
        final String text = new String(Files.readAllBytes(header.toPath()), StandardCharsets.UTF_8);
        assertEquals(1, count(text, "constexpr bool groupV2Send = false;"));
        assertEquals(0, count(text, "constexpr bool groupV2Send = true;"));
    }

    @Test
    public void every_begin_we_send_takes_its_version_from_the_switch() throws IOException
    {
        final String ngc = code("NgcGroupFileTransfer.java");
        final String fromSwitch = "final byte version = sendVersionOf(fileSize, LargeFileRules.GROUP_V2_SEND);";
        for (final String head : new String[]{"private static void sendChunkedFrom(",
                                              "private static void sendGroupFileSelectiveOnWorker("})
        {
            final String send = body(ngc, head);
            final int version = send.indexOf(fromSwitch);
            final int begin = send.indexOf("beginPacketFor(g, msgId, fileSize, totalChunks, version, ");
            assertTrue(head, version > 0 && begin > version);
            assertEquals(head, 1, count(send, "final byte version"));
            assertEquals(head, 1, count(send, "beginPacketFor("));
        }
        // Those two are the BEGINs of a group file we send; only beginPacketFor builds a v2 one.
        assertEquals("its definition and the two sends", 3, count(ngc, "beginPacketFor("));
        assertEquals(1, count(body(ngc, "static byte[] beginPacketFor("), "LargeFileRules.beginV2("));
        final List<String> building = new ArrayList<>();
        final File[] sources = new File(JAVA).listFiles();
        assertNotNull(sources);
        for (final File source : sources)
        {
            if (source.getName().endsWith(".java") && code(source.getName()).contains("beginV2("))
            {
                building.add(source.getName());
            }
        }
        building.sort(null);
        assertEquals("[LargeFileRules.java, NgcGroupFileTransfer.java]", building.toString());
        assertEquals(1, count(code("NgcGroupFileTransfer.java"), "LargeFileRules.beginV2("));
        // The cap of the picker and of the words is the switch's.
        assertTrue(code("TRIFAGlobals.java").contains(
                "FT_OUTGOING_FILESIZE_NGC_MAX_TOTAL = LargeFileRules.GROUP_SEND_CAP_BYTES;"));
    }

    /**
     * KHANDAQ (MED-16, 24.12.2026): the chunks of a file of ours as its send counts them and as its send to one member
     * counts them, and those of a member's file as a restart restores it and as the request for what it misses counts
     * them, are LargeFileRules.chunks: ceil(size / 36,952), the vectors' "chunks". A count of their own rounded down
     * left the last, short chunk out. The one count of its own is a BEGIN's, of the payload it declares.
     */
    @Test
    public void every_count_of_a_group_files_chunks_is_the_one_of_the_rules() throws IOException
    {
        assertEquals(LargeFileRules.CHUNK_PAYLOAD, NgcGroupFileTransfer.CHUNK_PAYLOAD_MAX);
        final String ngc = code("NgcGroupFileTransfer.java");
        final List<String> own = new ArrayList<>();
        for (final String head : new String[]{"private static void sendChunkedFrom(",
                                              "private static void sendGroupFileSelectiveOnWorker(",
                                              "private static IncomingAssembly restoreAssemblyFromMessage(",
                                              "static void sendFileResendRequest("})
        {
            if (count(body(ngc, head), "final int totalChunks = (int) LargeFileRules.chunks(") != 1)
            {
                own.add(head);
            }
        }
        assertEquals("counts of their own", "[]", own.toString());
        assertEquals(1, count(body(ngc, "static boolean isValidBeginScalars("), " - 1L) / chunkPayload"));
        assertEquals(1, count(ngc, " - 1L) / chunkPayload"));
        // A BEGIN that comes is held to the rule of its own version (NgcGroupFileChunkBoundsTest): of v1, 200 MiB.
        assertEquals(1, count(body(ngc, "static void handleIncomingBegin("),
                              "if (!isValidBeginScalars(v2 != null, totalSize, chunkPayload, totalChunks))"));
        assertEquals("its definition and the BEGIN's check", 2, count(ngc, "isValidBeginScalars("));
    }

    @Test
    public void with_v2_sending_on_a_file_over_200_mib_goes_as_v2_and_is_read_as_it_went()
    {
        assertEquals(2L * GIB, LargeFileRules.groupSendCap(true));
        assertEquals(NgcGroupFileTransfer.VERSION_V1, NgcGroupFileTransfer.sendVersionOf(200L * MIB, true));
        assertEquals(0, NgcGroupFileTransfer.sendVersionOf(2L * GIB + 1L, true));
        assertEquals(0, NgcGroupFileTransfer.sendVersionOf(0L, true));

        for (final long size : new long[]{200L * MIB + 1L, 300_000_000L, 2L * GIB})
        {
            // The sender: the BEGIN of its first offer, with the notice that goes after it (sendChunkedFrom).
            final byte version = NgcGroupFileTransfer.sendVersionOf(size, true);
            assertEquals("size " + size, NgcGroupFileTransfer.VERSION_V2, version);
            final int chunks = chunks(size);
            final byte[] begin = NgcGroupFileTransfer.beginPacketFor(message(), MSG_ID, size, chunks, version,
                                                                     NOTICE, true);
            assertNotNull("size " + size, begin);
            assertEquals(LargeFileRules.BEGIN_V2_LENGTH, begin.length);

            // The receiver (handleIncomingBegin): a v2 BEGIN whose size asks for v2, in the fields where v1 has them.
            final LargeFileRules.BeginV2 offer = LargeFileRules.parseBeginV2(begin);
            assertNotNull("size " + size, offer);
            assertEquals(NgcGroupFileTransfer.VERSION_V2, NgcGroupFileTransfer.versionOf(offer.sizeBytes));
            assertEquals(size, offer.sizeBytes);
            assertEquals(chunks, offer.chunks);
            assertEquals("clip.mp4", offer.name);
            assertArrayEquals(MSG_ID, offer.msgId);
            assertArrayEquals("the hash the copy kept", FILE_HASH, offer.fileSha256);
            assertArrayEquals("the notice it hides", LargeFileRules.noticeHash(NOTICE), offer.noticeHash);
            assertEquals(size, ByteBuffer.wrap(begin, 299, 8).getLong());
            final int chunkPayload = ByteBuffer.wrap(begin, 307, 4).getInt();
            assertEquals(LargeFileRules.CHUNK_PAYLOAD, chunkPayload);
            assertEquals(chunks, ByteBuffer.wrap(begin, 311, 4).getInt());

            // The last chunk from the sender, short, in the version of its file: the receiver admits it
            // (handleIncomingChunk).
            final int last = chunks - 1;
            final int lastBytes = (int) (size - (long) last * chunkPayload);
            final byte[] chunk = NgcGroupFileTransfer.buildChunkPacket(MSG_ID, last, new byte[lastBytes], lastBytes,
                                                                       version);
            assertEquals(NgcGroupFileTransfer.versionOf(offer.sizeBytes), chunk[6]);
            assertEquals(NgcGroupFileTransfer.PKT_FILE_CHUNK, chunk[7]);
            assertTrue("size " + size, NgcGroupFileTransfer.isValidFileChunkHeader(
                    ByteBuffer.wrap(chunk, 40, 4).getInt(), ByteBuffer.wrap(chunk, 44, 4).getInt(), chunk.length,
                    (int) offer.chunks, chunkPayload, offer.sizeBytes));

            // The receiver asks for the first and the last chunk in the version of the file (sendFileResendRequest);
            // the sender takes a request of its version and reads those two (handleIncomingFileRequest).
            final byte[][] requests = NgcGroupFileTransfer.buildListedFileRequestPackets(
                    MSG_ID, new int[]{0, last}, NgcGroupFileTransfer.versionOf(offer.sizeBytes));
            assertEquals(1, requests.length);
            assertEquals(NgcGroupFileTransfer.versionOf(size), requests[0][6]);
            assertEquals(NgcGroupFileTransfer.PKT_FILE_REQUEST, requests[0][7]);
            final boolean[] wanted = NgcGroupFileTransfer.parseWantedChunks(requests[0], requests[0].length, size);
            assertNotNull("size " + size, wanted);
            assertEquals(chunks, wanted.length);
            int asked = 0;
            for (final boolean w : wanted)
            {
                asked += w ? 1 : 0;
            }
            assertEquals(2, asked);
            assertTrue(wanted[0]);
            assertTrue(wanted[last]);
        }
    }

    private static GroupMessage message()
    {
        final GroupMessage g = new GroupMessage();
        g.group_identifier = GROUP;
        g.msg_id_hash = GroupFileHashes.hex(MSG_ID);
        g.file_name = "clip.mp4";
        // A file of ours: another member's goes under the BEGIN its author sent (GroupFileHolderTest).
        g.direction = 1;
        return g;
    }

    private static int chunks(final long size)
    {
        return (int) LargeFileRules.chunks(size);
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

    private static String code(final String name) throws IOException
    {
        return AntispamOnRequestTest.code(
                new String(Files.readAllBytes(new File(JAVA + name).toPath()), StandardCharsets.UTF_8));
    }

    private static String body(final String text, final String head)
    {
        final int at = text.indexOf(head);
        assertTrue(head + " not found", at >= 0);
        final int open = text.indexOf('{', at);
        int depth = 0;
        for (int i = open; i < text.length(); i++)
        {
            if (text.charAt(i) == '{')
            {
                depth++;
            }
            else if (text.charAt(i) == '}' && --depth == 0)
            {
                return text.substring(at, i + 1);
            }
        }
        throw new AssertionError(head + " has no end");
    }
}
