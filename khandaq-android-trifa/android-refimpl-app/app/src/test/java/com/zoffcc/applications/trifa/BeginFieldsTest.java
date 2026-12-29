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
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4): the fields of a group BEGIN, and of the tail of a record of its
 * file, as a member reads them, against the vectors every client runs (fieldsConstants, tailFields, beginV2Fields,
 * tailFieldsRead, beginV2FieldsRead, captionRows), read from the repository.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class BeginFieldsTest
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
    public void the_constants_are_those_of_the_vectors()
    {
        final JsonObject c = vectors.getAsJsonObject("fieldsConstants");
        assertEquals(c.get("fieldHeader").getAsInt(), BeginFields.FIELD_HEADER);
        assertEquals(c.get("captionType").getAsInt(), BeginFields.FIELD_CAPTION);
        assertEquals(c.get("captionMaxMessages").getAsInt(), BeginFields.CAPTION_MAX_MESSAGES);
        assertEquals(c.get("messageMaxBytes").getAsInt(), BeginFields.MESSAGE_MAX_BYTES);
        assertEquals(c.get("tailKindNone").getAsInt(), BeginFields.TAIL_KIND_NONE);
        assertEquals(c.get("tailMaxBytes").getAsInt(), BeginFields.TAIL_MAX_BYTES);
        assertEquals(c.get("beginV2Length").getAsInt(), BeginFields.BEGIN_V2_LENGTH);
        assertEquals(c.get("beginV2MaxBytes").getAsInt(), BeginFields.BEGIN_V2_MAX_BYTES);
        // The most of a tail the fields are read in is the most the signature of a file covers (rule 3).
        assertEquals(GroupFileSignature.MAX_TAIL, BeginFields.TAIL_MAX_BYTES);
    }

    @Test
    public void the_caption_of_a_photo_is_read_after_its_poster_and_its_record_says_the_same()
    {
        final JsonObject v = vectors.getAsJsonObject("tailFields");
        final byte[] begin = hex(v.get("expectHex"));
        final byte[] tail = hex(v.get("expectTailHex"));
        final byte[] fields = hex(v.get("expectFieldsHex"));
        assertEquals(v.get("expectLength").getAsInt(), begin.length);
        assertEquals(begin.length - fields.length, BeginFields.at(begin, begin.length));
        final BeginFields.Caption caption = BeginFields.ofBegin(begin, begin.length);
        assertNotNull(caption);
        assertMessages("tailFields", v.getAsJsonArray("captionHex"), caption.messages);
        assertArrayEquals(NgcHistSig.sha256Public(tail), caption.sourceSha256);

        // The record of the file with that tail (rule 5): the same caption, under the same hash.
        assertEquals(tail.length - fields.length, BeginFields.atTail(fileIdOf(begin), nameOf(begin), tail));
        final BeginFields.Caption record = BeginFields.ofRecordTail(fileIdOf(begin), nameOf(begin), tail);
        assertNotNull(record);
        assertMessages("tailFields as a record", v.getAsJsonArray("captionHex"), record.messages);
        assertArrayEquals(caption.sourceSha256, record.sourceSha256);

        // A byte less: the caption runs past what came, and says nothing.
        assertNull(BeginFields.ofBegin(begin, begin.length - 1));
    }

    @Test
    public void the_caption_of_a_begin_of_v2_is_read_from_its_byte_355()
    {
        final JsonObject v = vectors.getAsJsonObject("beginV2Fields");
        final byte[] bare = hex(v.get("beginHex"));
        final byte[] begin = hex(v.get("expectHex"));
        assertEquals(v.get("expectLength").getAsInt(), begin.length);
        assertArrayEquals(bare, Arrays.copyOf(begin, BeginFields.BEGIN_V2_LENGTH));
        assertEquals(BeginFields.BEGIN_V2_LENGTH, BeginFields.at(begin, begin.length));
        final BeginFields.Caption caption = BeginFields.ofBegin(begin, begin.length);
        assertNotNull(caption);
        assertMessages("beginV2Fields", v.getAsJsonArray("captionHex"), caption.messages);
        assertArrayEquals(NgcHistSig.sha256Public(hex(v.get("expectFieldsHex"))), caption.sourceSha256);
        assertNull("no field", BeginFields.ofBegin(bare, bare.length));
        // A BEGIN of v2 with the largest caption goes as one file packet here.
        assertEquals(v.get("maxBytes").getAsInt(), BeginFields.BEGIN_V2_MAX_BYTES);
        assertTrue(v.get("largestCaptionLength").getAsInt() <= BeginFields.BEGIN_V2_MAX_BYTES);
    }

    @Test
    public void every_tail_is_read_as_the_vectors_read_it_in_a_begin_and_in_a_record()
    {
        final JsonArray cases = vectors.getAsJsonArray("tailFieldsRead");
        assertTrue(cases.size() > 0);
        for (final JsonElement e : cases)
        {
            final JsonObject one = e.getAsJsonObject();
            final String what = one.get("what").getAsString();
            final byte[] begin = hex(one.get("hex"));
            final byte[] tail = Arrays.copyOfRange(begin, Math.min(BeginTail.BEGIN_V1_LENGTH, begin.length),
                                                   begin.length);
            final JsonElement expect = one.get("expect");
            assertCaption(what, expect, tail, BeginFields.ofBegin(begin, begin.length));
            // The record of the same file with the same tail (rule 5: tail_for).
            assertCaption(what + " (record)", expect, tail,
                          BeginFields.ofRecordTail(fileIdOf(begin), nameOf(begin), tail));
        }
    }

    @Test
    public void every_begin_of_v2_is_read_as_the_vectors_read_it()
    {
        final JsonArray cases = vectors.getAsJsonArray("beginV2FieldsRead");
        assertTrue(cases.size() > 0);
        for (final JsonElement e : cases)
        {
            final JsonObject one = e.getAsJsonObject();
            final String what = one.get("what").getAsString();
            final byte[] begin = hex(one.get("hex"));
            final byte[] after = Arrays.copyOfRange(begin, Math.min(BeginFields.BEGIN_V2_LENGTH, begin.length),
                                                    begin.length);
            assertCaption(what, one.get("expect"), after, BeginFields.ofBegin(begin, begin.length));
        }
    }

    @Test
    public void the_rows_of_a_caption_are_dated_one_ms_apart_after_the_row_of_its_file()
    {
        final JsonArray cases = vectors.getAsJsonArray("captionRows");
        assertTrue(cases.size() > 0);
        for (final JsonElement e : cases)
        {
            final JsonObject one = e.getAsJsonObject();
            final long fileRowMs = one.get("fileRowMs").getAsLong();
            final JsonArray expect = one.getAsJsonArray("expect");
            assertEquals(one.get("messages").getAsInt(), expect.size());
            for (int j = 0; j < expect.size(); j++)
            {
                assertEquals(expect.get(j).getAsLong(), BeginFields.rowMs(fileRowMs, j));
            }
        }
    }

    /** What a case expects: no caption (null), or its messages, under the hash of the bytes they came in. */
    private static void assertCaption(final String what, final JsonElement expect, final byte[] source,
                                      final BeginFields.Caption caption)
    {
        if (expect.isJsonNull())
        {
            assertNull(what, caption);
            return;
        }
        assertNotNull(what, caption);
        assertMessages(what, expect.getAsJsonObject().getAsJsonArray("captionHex"), caption.messages);
        assertArrayEquals(what, NgcHistSig.sha256Public(source), caption.sourceSha256);
    }

    private static void assertMessages(final String what, final JsonArray expected, final List<byte[]> messages)
    {
        assertEquals(what, expected.size(), messages.size());
        for (int i = 0; i < expected.size(); i++)
        {
            assertArrayEquals(what + " " + i, hex(expected.get(i)), messages.get(i));
        }
    }

    /** The id of the file a BEGIN offers. */
    private static byte[] fileIdOf(final byte[] begin)
    {
        return Arrays.copyOfRange(begin, 8, 40);
    }

    /** The name field of a BEGIN up to its first zero byte, as a record carries it. */
    private static byte[] nameOf(final byte[] begin)
    {
        int end = 44;
        while (end < 44 + 255 && end < begin.length && begin[end] != 0)
        {
            end++;
        }
        return Arrays.copyOfRange(begin, 44, end);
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
