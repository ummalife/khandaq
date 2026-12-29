package com.zoffcc.applications.trifa;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4): the fields of a group BEGIN of ours as a sender writes them,
 * against the vectors every client runs (tailFieldsWrite, tailFields, beginV2Fields, and the tails of kind 00 of
 * tailFieldsRead), read from the repository; what a sender writes, a member reads back (BeginFields).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class BeginFieldsWriteTest
{
    private static final String VECTORS = "../../../tools/large-files/large_file_vectors.json";
    private static JsonObject vectors;

    @BeforeClass
    public static void load() throws Exception
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        vectors = JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                            .getAsJsonObject();
    }

    @Test
    public void the_switch_is_off_in_this_build()
    {
        assertFalse(GroupCaptionFields.SEND);
    }

    /**
     * tailFieldsWrite: the field of each caption, by the lengths of its messages, and the room it leaves the poster
     * of a tail of v1; none for a caption that is never written. What is written, a member reads back: in the tail of
     * a photo where it has room, in a BEGIN of v2 where it has none there.
     */
    @Test
    public void a_caption_field_is_written_as_the_vectors_write_it_and_read_back()
    {
        final byte[] beginV2 = hex(vectors.getAsJsonObject("beginV2Fields").get("beginHex"));
        final JsonArray cases = vectors.getAsJsonArray("tailFieldsWrite");
        assertEquals(10, cases.size());
        for (final JsonElement e : cases)
        {
            final JsonObject one = e.getAsJsonObject();
            final String what = one.get("what").getAsString();
            final List<byte[]> messages = new ArrayList<>();
            for (final JsonElement length : one.getAsJsonArray("messageLengths"))
            {
                final byte[] message = new byte[length.getAsInt()];
                Arrays.fill(message, (byte) 'a');
                messages.add(message);
            }
            final byte[] field = BeginFields.captionField(messages);
            if (one.get("expectFieldsLength").isJsonNull())
            {
                assertNull(what, field);
                assertEquals(what, -1, BeginFields.posterRoom(field));
                continue;
            }
            assertNotNull(what, field);
            assertEquals(what, one.get("expectFieldsLength").getAsInt(), field.length);
            final int room = BeginFields.posterRoom(field);
            assertEquals(what, one.get("expectPosterRoom").isJsonNull() ? -1 : one.get("expectPosterRoom").getAsInt(),
                         room);

            final byte[] tail = BeginTail.writeWithFields(LargeFileRules.TheirFileKind.PHOTO, 4032, 3024, 0L, null,
                                                          field);
            if (room < 0)
            {
                assertNull(what + ": no room in a tail of v1", tail);
            }
            else
            {
                assertNotNull(what, tail);
                final byte[] begin = concat(beginOfV1("IMG_2041.jpg", 3_600_000L), tail);
                assertRead(what + " (v1)", messages, BeginFields.ofBegin(begin, begin.length));
            }
            final byte[] v2 = BeginFields.withField(beginV2, field);
            assertNotNull(what + " (v2)", v2);
            assertRead(what + " (v2)", messages, BeginFields.ofBegin(v2, v2.length));
        }
    }

    /** tailFields: every byte of the BEGIN of a photo with its poster and a caption of three messages. */
    @Test
    public void the_tail_of_a_photo_with_its_caption_is_written_byte_for_byte()
    {
        final JsonObject v = vectors.getAsJsonObject("tailFields");
        final byte[] field = BeginFields.captionField(messagesOf(v.getAsJsonArray("captionHex")));
        assertArrayEquals(hex(v.get("expectFieldsHex")), field);
        assertEquals(v.get("expectPosterRoom").getAsInt(), BeginFields.posterRoom(field));
        final byte[] tail = BeginTail.writeWithFields(LargeFileRules.TheirFileKind.PHOTO, v.get("width").getAsInt(),
                                                      v.get("height").getAsInt(), v.get("durationMs").getAsLong(),
                                                      hex(v.get("posterHex")), field);
        assertArrayEquals(hex(v.get("expectTailHex")), tail);
        final long size = v.get("size").getAsLong();
        final byte[] name = v.get("name").getAsString().getBytes(StandardCharsets.UTF_8);
        final byte[] begin = NgcGroupFileTransfer.beginOfV1(hex(v.get("msgIdHex")), name, size,
                                                            (int) LargeFileRules.chunks(size), 0L);
        final byte[] whole = concat(begin, tail);
        assertEquals(v.get("expectLength").getAsInt(), whole.length);
        assertArrayEquals(hex(v.get("expectHex")), whole);
        // With no field, the tail is the one of a photo as before.
        assertArrayEquals(BeginTail.write(LargeFileRules.TheirFileKind.PHOTO, 4032, 3024, 0L, hex(v.get("posterHex"))),
                          BeginTail.writeWithFields(LargeFileRules.TheirFileKind.PHOTO, 4032, 3024, 0L,
                                                    hex(v.get("posterHex")), null));
    }

    /**
     * The tails of kind 00 of tailFieldsRead, as a sender writes them: a file without a picture with the text sent with
     * it, and a forwarded voice note with its line. Kind 00 says nothing of the file and holds fields alone.
     */
    @Test
    public void a_file_without_a_picture_writes_its_caption_in_a_tail_of_kind_00()
    {
        int written = 0;
        for (final JsonElement e : vectors.getAsJsonArray("tailFieldsRead"))
        {
            final JsonObject one = e.getAsJsonObject();
            final String what = one.get("what").getAsString();
            if (!what.contains("a tail of kind 00, and"))
            {
                continue;
            }
            final byte[] begin = hex(one.get("hex"));
            final byte[] tail = Arrays.copyOfRange(begin, BeginTail.BEGIN_V1_LENGTH, begin.length);
            final byte[] field = BeginFields.captionField(
                    messagesOf(one.getAsJsonObject("expect").getAsJsonArray("captionHex")));
            assertNotNull(what, field);
            assertArrayEquals(what, tail,
                              BeginTail.writeWithFields(LargeFileRules.TheirFileKind.FILE, 0, 0, 0L, null, field));
            written++;
        }
        assertEquals(2, written);

        final byte[] field = BeginFields.captionField(
                Collections.singletonList("The notes of today".getBytes(StandardCharsets.UTF_8)));
        assertNotNull(field);
        assertNull("sides", BeginTail.writeWithFields(LargeFileRules.TheirFileKind.FILE, 640, 480, 0L, null, field));
        assertNull("a length", BeginTail.writeWithFields(LargeFileRules.TheirFileKind.FILE, 0, 0, 12_000L, null,
                                                         field));
        assertNull("a poster", BeginTail.writeWithFields(LargeFileRules.TheirFileKind.FILE, 0, 0, 0L, new byte[5],
                                                         field));
        assertNull("no field", BeginTail.writeWithFields(LargeFileRules.TheirFileKind.FILE, 0, 0, 0L, null, null));
    }

    /** A tail of v1 never passes 12,303 bytes: the poster takes what the field leaves, and the caption goes whole. */
    @Test
    public void a_tail_stays_within_12303_bytes_and_the_poster_gives_way()
    {
        final List<byte[]> three = new ArrayList<>();
        for (int i = 0; i < 3; i++)
        {
            final byte[] message = new byte[BeginFields.MESSAGE_MAX_BYTES];
            Arrays.fill(message, (byte) 'b');
            three.add(message);
        }
        final byte[] field = BeginFields.captionField(three);
        assertNotNull(field);
        final int room = BeginFields.posterRoom(field);
        assertEquals(8_162, room);

        final byte[] within = BeginTail.writeWithFields(LargeFileRules.TheirFileKind.VIDEO, 1920, 1080, 3_723_000L,
                                                        new byte[room], field);
        assertNotNull(within);
        assertEquals(BeginFields.TAIL_MAX_BYTES, within.length);
        assertNull(BeginTail.writeWithFields(LargeFileRules.TheirFileKind.VIDEO, 1920, 1080, 3_723_000L,
                                             new byte[room + 1], field));

        final byte[] bare = BeginTail.writeWithFields(LargeFileRules.TheirFileKind.VIDEO, 1920, 1080, 3_723_000L, null,
                                                      field);
        assertNotNull(bare);
        assertEquals(BeginTail.HEADER + field.length, bare.length);
        final byte[] begin = concat(beginOfV1("lesson.mp4", 155_100_000L), bare);
        assertRead("no poster", three, BeginFields.ofBegin(begin, begin.length));
    }

    /** beginV2Fields: a BEGIN of v2 carries its caption after its 355 bytes, within the 37,000 bytes of a packet. */
    @Test
    public void a_begin_of_v2_carries_its_caption_after_its_355_bytes()
    {
        final JsonObject v = vectors.getAsJsonObject("beginV2Fields");
        final byte[] bare = hex(v.get("beginHex"));
        assertEquals(BeginFields.BEGIN_V2_LENGTH, bare.length);
        final byte[] field = BeginFields.captionField(messagesOf(v.getAsJsonArray("captionHex")));
        assertArrayEquals(hex(v.get("expectFieldsHex")), field);
        final byte[] begin = BeginFields.withField(bare, field);
        assertNotNull(begin);
        assertEquals(v.get("expectLength").getAsInt(), begin.length);
        assertArrayEquals(hex(v.get("expectHex")), begin);

        final List<byte[]> largest = new ArrayList<>();
        for (int i = 0; i < BeginFields.CAPTION_MAX_MESSAGES; i++)
        {
            final byte[] message = new byte[BeginFields.MESSAGE_MAX_BYTES];
            Arrays.fill(message, (byte) 'a');
            largest.add(message);
        }
        final byte[] most = BeginFields.withField(bare, BeginFields.captionField(largest));
        assertNotNull(most);
        assertEquals(v.get("largestCaptionLength").getAsInt(), most.length);
        assertTrue(most.length <= v.get("maxBytes").getAsInt());

        assertNull("past a packet of a file",
                   BeginFields.withField(bare, new byte[BeginFields.BEGIN_V2_MAX_BYTES - bare.length + 1]));
        assertNull("no field", BeginFields.withField(bare, null));
        assertNull("not the 355 bytes of a BEGIN of v2",
                   BeginFields.withField(Arrays.copyOf(bare, BeginFields.BEGIN_V2_LENGTH - 1), field));
    }

    private static void assertRead(final String what, final List<byte[]> messages,
                                   final BeginFields.Caption caption)
    {
        assertNotNull(what, caption);
        assertEquals(what, messages.size(), caption.messages.size());
        for (int i = 0; i < messages.size(); i++)
        {
            assertArrayEquals(what + " " + i, messages.get(i), caption.messages.get(i));
        }
    }

    private static byte[] beginOfV1(final String name, final long size)
    {
        final byte[] fileId = new byte[32];
        for (int i = 0; i < fileId.length; i++)
        {
            fileId[i] = (byte) i;
        }
        return NgcGroupFileTransfer.beginOfV1(fileId, name.getBytes(StandardCharsets.UTF_8), size,
                                              (int) LargeFileRules.chunks(size), 0L);
    }

    private static List<byte[]> messagesOf(final JsonArray hexes)
    {
        final List<byte[]> out = new ArrayList<>();
        for (final JsonElement e : hexes)
        {
            out.add(hex(e));
        }
        return out;
    }

    private static byte[] concat(final byte[] a, final byte[] b)
    {
        final byte[] out = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    private static byte[] hex(final JsonElement value)
    {
        final String text = value.getAsString();
        final byte[] out = new byte[text.length() / 2];
        for (int i = 0; i < out.length; i++)
        {
            out[i] = (byte) Integer.parseInt(text.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }
}
