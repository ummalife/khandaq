package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static com.zoffcc.applications.trifa.TRIFAGlobals.KHANDAQ_MAX_FILE_TRANSFER_BYTES;
import static com.zoffcc.applications.trifa.ToxVars.TOX_MAX_FILENAME_LENGTH;
import static com.zoffcc.applications.trifa.ToxVars.TOX_MAX_NGC_FILE_AND_HEADER_SIZE;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (29.11.2026, owner: the files sent from the desktop did not reach the phones of a group): the packets a
 * desktop sends into a group for a file, as the receiver of this app reads them. The bytes are the desktop's: built
 * here by the TRIfA layout, they hash to the digests that the desktop's test
 * TestCoreGroupFile::theFilesOfOursGoAsThePhonesReadThem pins for what its own builders make (Core::groupFilePackets).
 * One file of one packet (0x11, 16 bytes), and one of a BEGIN (0x12) and two chunks (0x13), the last one short (37001
 * bytes). The create time of both is zero, as the desktop sends it.
 * <p>
 * The readers and the checks of the receiver run on them here. The handlers around them need the native toxcore and
 * the database, so the places they read the packets at are held against their source.
 */
public class NgcGroupFileFromDesktopTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final int FILE_HEADER = 6 + 1 + 1 + 32 + 4 + 255;
    private static final byte[] NOTE = content(16, 7, 3, 256);
    private static final byte[] PHOTO = content(37001, 31, 11, 251);

    @Test
    public void the_packets_are_the_desktops()
    {
        assertEquals(Arrays.asList("c2ccbc2bd5b305716ed2913f232bb667cf8d70e3a26043d7f8da21362acb5d6e"),
                     digests(packets("note.txt", NOTE)));
        assertEquals(Arrays.asList("db2d20ccc472357ae6e1b489579fd3566b66a2d10faced52810aafd4de8e741c",
                                   "93c9d4f05b80942220fd3b3a0fca4ab2a4a92cbd9201362cbf72d44cd0e71827",
                                   "7493337e6b4636b12bc459605031d901783be7dd0a9b5e7c39fa2469ac2c32d7"),
                     digests(packets("photo.jpg", PHOTO)));
    }

    @Test
    public void a_file_of_one_packet_reads_as_the_desktop_sent_it()
    {
        final byte[] packet = packets("note.txt", NOTE).get(0);

        // The callback hands a packet of this length and type to the handler of a file of one packet.
        final String callback = bare(method(read(JAVA + "MainActivity.java"),
                                            "static void android_tox_callback_group_custom_packet_cb_method("));
        assertTrue(callback.contains(bare("final long header_ngc_histsync_and_files = 6 + 1 + 1 + 32 + 4 + 255;")));
        assertBefore(callback,
                     bare("if ((length <= TOX_MAX_NGC_FILE_AND_HEADER_SIZE) && (length >= "
                          + "(header_ngc_histsync_and_files + 1)))"),
                     bare("if ((data[6] == (byte) 0x1) && (data[7] == (byte) 0x11)) { handle_incoming_group_file("
                          + "group_number, peer_id, data, length, header_ngc_histsync_and_files);"));
        assertTrue(packet.length <= TOX_MAX_NGC_FILE_AND_HEADER_SIZE && packet.length >= FILE_HEADER + 1);
        assertEquals(0x01, packet[6]);
        assertEquals(0x11, packet[7]);

        // The handler reads the id, the name and the data where the desktop put them.
        final String handler = bare(method(read(JAVA + "HelperGroup.java"),
                                           "static void handle_incoming_group_file(long group_number,"));
        assertTrue(handler.contains(bare("hash_bytes.put(data, 8, 32);")));
        assertTrue(handler.contains(bare("filename_bytes.put(data, 8 + 32 + 4, TOX_MAX_FILENAME_LENGTH);")));
        assertTrue(handler.contains(bare("filename = utf8_string_from_bytes_with_padding(filename_bytes,")));
        assertTrue(handler.contains(bare("long file_size = length - header;")));
        assertArrayEquals(fileId(), Arrays.copyOfRange(packet, 8, 40));
        final ByteBuffer name = ByteBuffer.allocateDirect(TOX_MAX_FILENAME_LENGTH);
        name.put(packet, 8 + 32 + 4, TOX_MAX_FILENAME_LENGTH);
        assertEquals("note.txt",
                     HelperGeneric.utf8_string_from_bytes_with_padding(name, TOX_MAX_FILENAME_LENGTH, "image.jpg"));
        assertEquals(NOTE.length, packet.length - FILE_HEADER);
        assertArrayEquals(NOTE, Arrays.copyOfRange(packet, FILE_HEADER, packet.length));
    }

    @Test
    public void a_file_of_chunks_passes_the_checks_of_the_receiver() throws Exception
    {
        final List<byte[]> packets = packets("photo.jpg", PHOTO);
        assertEquals(3, packets.size());
        final String source = bare(read(JAVA + "NgcGroupFileTransfer.java"));

        // The router takes each to its handler: the BEGIN, then the chunks.
        final String router = bare(method(read(JAVA + "MainActivity.java"),
                                          "private static boolean routeNgcChunkedFileTransferPacket("));
        assertTrue(router.contains(bare("length < NgcGroupFileTransfer.FILE_REQUEST_HEADER\n"
                                        + "|| length > TOX_MAX_NGC_FILE_AND_HEADER_SIZE")));
        assertTrue(router.contains(bare("if (data[7] == NgcGroupFileTransfer.PKT_FILE_BEGIN\n"
                                        + "&& length >= NgcGroupFileTransfer.FILE_BEGIN_HEADER)")));
        assertTrue(router.contains(bare("if (data[7] == NgcGroupFileTransfer.PKT_FILE_CHUNK\n"
                                        + "&& length >= (NgcGroupFileTransfer.FILE_CHUNK_HEADER + 1))")));
        for (final byte[] packet : packets)
        {
            assertArrayEquals(new byte[]{0x66, 0x77, (byte) 0x88, 0x11, 0x34, 0x35, 0x01},
                              Arrays.copyOfRange(packet, 0, 7));
            assertTrue(packet.length >= NgcGroupFileTransfer.FILE_REQUEST_HEADER
                       && packet.length <= TOX_MAX_NGC_FILE_AND_HEADER_SIZE);
            assertArrayEquals(fileId(), Arrays.copyOfRange(packet, 8, 40));
        }
        final byte[] begin = packets.get(0);
        assertEquals(NgcGroupFileTransfer.PKT_FILE_BEGIN, begin[7]);
        assertEquals(NgcGroupFileTransfer.FILE_BEGIN_HEADER, begin.length);

        // The BEGIN reads as the file the desktop offers, and its numbers pass the checks of handleIncomingBegin.
        assertTrue(source.contains(bare("final String displayFilename = resolveDisplayFilename(data, 44, 255);\n"
                                        + "final long totalSize = readU64Be(data, 299);\n"
                                        + "final int chunkPayload = readU32Be(data, 307);\n"
                                        + "final int totalChunks = readU32Be(data, 311);")));
        assertEquals("photo.jpg", reader("resolveDisplayFilename", int.class, int.class).invoke(null, begin, 44, 255));
        final long totalSize = (Long) reader("readU64Be", int.class).invoke(null, begin, 299);
        final int chunkPayload = (Integer) reader("readU32Be", int.class).invoke(null, begin, 307);
        final int totalChunks = (Integer) reader("readU32Be", int.class).invoke(null, begin, 311);
        assertEquals(PHOTO.length, totalSize);
        assertTrue(totalSize <= KHANDAQ_MAX_FILE_TRANSFER_BYTES);
        assertEquals(NgcGroupFileTransfer.CHUNK_PAYLOAD_MAX, chunkPayload);
        assertEquals(2, totalChunks);
        assertEquals((totalSize + chunkPayload - 1L) / chunkPayload, totalChunks);

        // Each chunk passes its bounds, and together they are the file.
        assertTrue(source.contains(bare("final int chunkIndex = readU32Be(data, 40);\n"
                                        + "final int chunkSize = readU32Be(data, 44);")));
        assertTrue(source.contains(bare("isValidFileChunkHeader(chunkIndex, chunkSize, length, asm.totalChunks, "
                                        + "asm.chunkPayload,\nasm.totalSize)")));
        assertTrue(source.contains(bare("Arrays.copyOfRange(data, FILE_CHUNK_HEADER, FILE_CHUNK_HEADER + chunkSize)")));
        final ByteArrayOutputStream file = new ByteArrayOutputStream();
        for (int i = 1; i < packets.size(); i++)
        {
            final byte[] chunk = packets.get(i);
            assertEquals(NgcGroupFileTransfer.PKT_FILE_CHUNK, chunk[7]);
            final int chunkIndex = (Integer) reader("readU32Be", int.class).invoke(null, chunk, 40);
            final int chunkSize = (Integer) reader("readU32Be", int.class).invoke(null, chunk, 44);
            assertEquals(i - 1, chunkIndex);
            assertTrue(NgcGroupFileTransfer.isValidFileChunkHeader(chunkIndex, chunkSize, chunk.length, totalChunks,
                                                                  chunkPayload, totalSize));
            file.write(chunk, NgcGroupFileTransfer.FILE_CHUNK_HEADER, chunkSize);
        }
        assertArrayEquals(PHOTO, file.toByteArray());
    }

    /** The packets of a file of the desktop, in the order it sends them (khandaq-desktop core.cpp). */
    private static List<byte[]> packets(final String name, final byte[] data)
    {
        final byte[] nameField = Arrays.copyOf(name.getBytes(StandardCharsets.UTF_8), 255);
        final List<byte[]> packets = new ArrayList<>();
        if (data.length <= ToxVars.TOX_MAX_NGC_FILESIZE)
        {
            packets.add(ByteBuffer.allocate(FILE_HEADER + data.length).put(head(0x11)).put(new byte[4])
                                  .put(nameField).put(data).array());
            return packets;
        }
        final int payload = TOX_MAX_NGC_FILE_AND_HEADER_SIZE - 48;
        final int count = (data.length + payload - 1) / payload;
        packets.add(ByteBuffer.allocate(FILE_HEADER + 16).put(head(0x12)).put(new byte[4]).put(nameField)
                              .putLong(data.length).putInt(payload).putInt(count).array());
        for (int index = 0; index < count; index++)
        {
            final int size = Math.min(payload, data.length - index * payload);
            packets.add(ByteBuffer.allocate(48 + size).put(head(0x13)).putInt(index).putInt(size)
                                  .put(data, index * payload, size).array());
        }
        return packets;
    }

    /** Magic, version 1, the type of the packet, and the file id 00..1F. */
    private static byte[] head(final int type)
    {
        return ByteBuffer.allocate(40).put(new byte[]{0x66, 0x77, (byte) 0x88, 0x11, 0x34, 0x35, 0x01, (byte) type})
                         .put(fileId()).array();
    }

    private static byte[] fileId()
    {
        final byte[] id = new byte[32];
        for (int i = 0; i < id.length; i++)
        {
            id[i] = (byte) i;
        }
        return id;
    }

    private static byte[] content(final int size, final int multiplier, final int offset, final int modulus)
    {
        final byte[] bytes = new byte[size];
        for (int i = 0; i < size; i++)
        {
            bytes[i] = (byte) ((i * multiplier + offset) % modulus);
        }
        return bytes;
    }

    private static List<String> digests(final List<byte[]> packets)
    {
        final List<String> hashes = new ArrayList<>();
        for (final byte[] packet : packets)
        {
            try
            {
                final StringBuilder hex = new StringBuilder();
                for (final byte b : MessageDigest.getInstance("SHA-256").digest(packet))
                {
                    hex.append(String.format("%02x", b & 0xff));
                }
                hashes.add(hex.toString());
            }
            catch (NoSuchAlgorithmException e)
            {
                throw new AssertionError(e);
            }
        }
        return hashes;
    }

    /** A reader of the receiver, private there: (byte[] data, int offset, ...). */
    private static Method reader(final String name, final Class<?>... rest) throws NoSuchMethodException
    {
        final Class<?>[] parameters = new Class<?>[rest.length + 1];
        parameters[0] = byte[].class;
        System.arraycopy(rest, 0, parameters, 1, rest.length);
        final Method method = NgcGroupFileTransfer.class.getDeclaredMethod(name, parameters);
        method.setAccessible(true);
        return method;
    }

    private static void assertBefore(final String source, final String first, final String then)
    {
        final int at = source.indexOf(first);
        assertTrue(first, at >= 0);
        assertTrue(then, source.indexOf(then, at) > at);
    }

    /** A method of a class at the usual indent: from its signature to the brace that closes it. */
    private static String method(final String source, final String signature)
    {
        final int start = source.indexOf(signature);
        assertTrue(signature, start >= 0);
        return source.substring(start, source.indexOf("\n    }\n", start));
    }

    private static String bare(final String source)
    {
        return source.replaceAll("\\s+", "");
    }

    private static String read(final String name)
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + name);
            if (f.isFile())
            {
                try
                {
                    return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
                }
                catch (IOException e)
                {
                    throw new AssertionError(name, e);
                }
            }
        }
        throw new AssertionError("not found: " + name);
    }
}
