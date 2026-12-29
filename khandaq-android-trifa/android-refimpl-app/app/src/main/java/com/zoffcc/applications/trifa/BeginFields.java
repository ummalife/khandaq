package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4): the fields of a group BEGIN, after the poster of a tail of v1
 * and after the 355 bytes of a BEGIN of v2, as a member reads them and as a sender writes them. The first field of
 * type 01 is the caption of the file, or the line of a forward of it. The reference is
 * tools/large-files/build_large_file_vectors.py (fields_at, read_fields, caption_messages, read_caption,
 * caption_rows_ms, caption_field, poster_room), checked against its vectors (BeginFieldsTest, BeginFieldsWriteTest).
 */
final class BeginFields
{
    /** A field: its type, then the length of its value. */
    static final int FIELD_HEADER = 3;
    static final int FIELD_CAPTION = 0x01;
    static final int CAPTION_MAX_MESSAGES = 14;
    /** The most one message of a group holds. */
    static final int MESSAGE_MAX_BYTES = 1372;
    /** A tail that holds fields alone: a file without a picture. */
    static final int TAIL_KIND_NONE = 0x00;
    /** The most the history keeps and serves of a tail: no field is read from a longer one. */
    static final int TAIL_MAX_BYTES = BeginTail.HEADER + BeginTail.POSTER_MAX_BYTES;
    static final int BEGIN_V2_LENGTH = LargeFileRules.BEGIN_V2_LENGTH;
    /** No file packet longer than this goes to the transfer here (TOX_MAX_NGC_FILE_AND_HEADER_SIZE). */
    static final int BEGIN_V2_MAX_BYTES = ToxVars.TOX_MAX_NGC_FILE_AND_HEADER_SIZE;

    private BeginFields()
    {
    }

    /** The caption the fields carry: its messages as they would go as texts, and the hash of the bytes they came in. */
    static final class Caption
    {
        /** One to 14 messages of the group, each of 1 to 1,372 bytes. */
        final List<byte[]> messages;
        /**
         * The SHA-256 of the tail of v1 that held them, of a BEGIN or of a record, or of the bytes of a BEGIN of v2
         * after its first 355: a BEGIN or a record names the rows of the caption only with a tail of this hash.
         */
        final byte[] sourceSha256;

        Caption(final List<byte[]> messages, final byte[] sourceSha256)
        {
            this.messages = Collections.unmodifiableList(messages);
            this.sourceSha256 = sourceSha256;
        }
    }

    /**
     * Where the fields of a group BEGIN read to {@code length} start (fields_at), or -1 when it holds none to read. A
     * BEGIN of v2 that section 3 takes has them from its byte 355. A BEGIN of v1 with a tail of at most 12,303 bytes
     * has them after the poster when BeginTail.of takes the tail, and after the header for a tail of kind 00 whose
     * sides, length and poster length are all 0.
     */
    static int at(@Nullable final byte[] begin, final int length)
    {
        if (begin == null || length < 8 || length > begin.length
            || !BeginTail.startsWith(begin, 0, BeginTail.FILE_MAGIC) || begin[7] != NgcGroupFileTransfer.PKT_FILE_BEGIN)
        {
            return -1;
        }
        if (begin[6] == NgcGroupFileTransfer.VERSION_V2)
        {
            return (LargeFileRules.parseBeginV2(Arrays.copyOf(begin, length)) != null) ? BEGIN_V2_LENGTH : -1;
        }
        if (begin[6] != NgcGroupFileTransfer.VERSION_V1 || length < BeginTail.BEGIN_V1_LENGTH + BeginTail.HEADER)
        {
            return -1;
        }
        final int fields = fieldsOfTail(begin, BeginTail.BEGIN_V1_LENGTH, length);
        if (fields < 0 || (!kindNone(begin, BeginTail.BEGIN_V1_LENGTH) && BeginTail.of(begin, length) == null))
        {
            return -1;
        }
        return BeginTail.BEGIN_V1_LENGTH + fields;
    }

    /**
     * Where the fields of the tail of a record (02 53) start, or -1: the tail read as that of a BEGIN of the record's
     * file id and name (BeginTail.ofRecord).
     *
     * @param name the name field of the record up to its first zero byte
     */
    static int atTail(@Nullable final byte[] fileId, @Nullable final byte[] name, @Nullable final byte[] tail)
    {
        if (tail == null)
        {
            return -1;
        }
        final int fields = fieldsOfTail(tail, 0, tail.length);
        if (fields < 0 || (!kindNone(tail, 0) && BeginTail.ofRecord(fileId, name, tail) == null))
        {
            return -1;
        }
        return fields;
    }

    /**
     * Where the fields of the tail from {@code from} to {@code length} start, counted from {@code from}: after the
     * header for kind 00, after the poster for another kind (whose reader has to take the tail too). -1 for a tail cut
     * short, of another magic or version, longer than 12,303 bytes, or of kind 00 with a side, a length or a poster.
     */
    private static int fieldsOfTail(final byte[] data, final int from, final int length)
    {
        final int size = length - from;
        if (size < BeginTail.HEADER || size > TAIL_MAX_BYTES || !BeginTail.startsWith(data, from, BeginTail.TAIL_MAGIC)
            || data[from + 3] != BeginTail.TAIL_VERSION)
        {
            return -1;
        }
        if (kindNone(data, from))
        {
            for (int i = from + 5; i < from + BeginTail.HEADER; i++)
            {
                if (data[i] != 0)
                {
                    return -1;
                }
            }
            return BeginTail.HEADER;
        }
        return BeginTail.HEADER + (((data[from + 13] & 0xFF) << 8) | (data[from + 14] & 0xFF));
    }

    private static boolean kindNone(final byte[] data, final int tailFrom)
    {
        return data[tailFrom + 4] == TAIL_KIND_NONE;
    }

    /**
     * The value of the first field of {@code type} in {@code data} from {@code from} to {@code to} (read_fields), or
     * null. A field of another type is passed over; a field whose header or value runs past the end ends the reading.
     */
    @Nullable
    static byte[] field(final byte[] data, final int from, final int to, final int type)
    {
        int i = from;
        while (i + FIELD_HEADER <= to)
        {
            final int length = ((data[i + 1] & 0xFF) << 8) | (data[i + 2] & 0xFF);
            if (i + FIELD_HEADER + length > to)
            {
                return null;
            }
            if ((data[i] & 0xFF) == type)
            {
                return Arrays.copyOfRange(data, i + FIELD_HEADER, i + FIELD_HEADER + length);
            }
            i += FIELD_HEADER + length;
        }
        return null;
    }

    /**
     * The messages of the value of a caption field (caption_messages), or null when it does not hold: a count of 0 or
     * over 14, a message empty, over 1,372 bytes or past the end of the value, or bytes left after the last message.
     */
    @Nullable
    static List<byte[]> captionMessages(@Nullable final byte[] value)
    {
        if (value == null || value.length < 1)
        {
            return null;
        }
        final int count = value[0] & 0xFF;
        if (count < 1 || count > CAPTION_MAX_MESSAGES)
        {
            return null;
        }
        final List<byte[]> messages = new ArrayList<>(count);
        int i = 1;
        for (int k = 0; k < count; k++)
        {
            final int length = (i + 2 <= value.length) ? (((value[i] & 0xFF) << 8) | (value[i + 1] & 0xFF)) : 0;
            if (length < 1 || length > MESSAGE_MAX_BYTES || i + 2 + length > value.length)
            {
                return null;
            }
            messages.add(Arrays.copyOfRange(value, i + 2, i + 2 + length));
            i += 2 + length;
        }
        return (i == value.length) ? messages : null;
    }

    /**
     * The caption in the fields of a group BEGIN read to {@code length} (read_caption), or null: only the first field
     * of type 01 counts, and one that does not hold says nothing.
     */
    @Nullable
    static Caption ofBegin(@Nullable final byte[] begin, final int length)
    {
        final int at = at(begin, length);
        if (at < 0)
        {
            return null;
        }
        final List<byte[]> messages = captionMessages(field(begin, at, length, FIELD_CAPTION));
        if (messages == null)
        {
            return null;
        }
        final int from = (begin[6] == NgcGroupFileTransfer.VERSION_V2) ? BEGIN_V2_LENGTH : BeginTail.BEGIN_V1_LENGTH;
        return new Caption(messages, NgcHistSig.sha256Public(Arrays.copyOfRange(begin, from, length)));
    }

    /** The caption in the fields of the tail of a record (02 53), as {@link #atTail} reads it, or null. */
    @Nullable
    static Caption ofRecordTail(@Nullable final byte[] fileId, @Nullable final byte[] name,
                                @Nullable final byte[] tail)
    {
        final int at = atTail(fileId, name, tail);
        if (at < 0)
        {
            return null;
        }
        final List<byte[]> messages = captionMessages(field(tail, at, tail.length, FIELD_CAPTION));
        return (messages == null) ? null : new Caption(messages, NgcHistSig.sha256Public(tail));
    }

    /**
     * When row {@code j} of a caption, from 0, is dated (caption_rows_ms): 1 + j ms after the row of its file, as its
     * author dates its own (docs/LONG-TEXTS.md 7.1).
     */
    static long rowMs(final long fileRowMs, final int j)
    {
        return fileRowMs + 1L + j;
    }

    /**
     * The field of a caption, type 01 (caption_field): its count, then each message of the group as it would go as a
     * text there, with its length; null when it is never written: no message or more than 14, a message empty or
     * over 1,372 bytes.
     */
    @Nullable
    static byte[] captionField(@Nullable final List<byte[]> messages)
    {
        if ((messages == null) || messages.isEmpty() || (messages.size() > CAPTION_MAX_MESSAGES))
        {
            return null;
        }
        int length = 1;
        for (final byte[] message : messages)
        {
            if ((message == null) || (message.length < 1) || (message.length > MESSAGE_MAX_BYTES))
            {
                return null;
            }
            length += 2 + message.length;
        }
        final ByteBuffer out = ByteBuffer.allocate(FIELD_HEADER + length).order(ByteOrder.BIG_ENDIAN);
        out.put((byte) FIELD_CAPTION);
        out.putShort((short) length);
        out.put((byte) messages.size());
        for (final byte[] message : messages)
        {
            out.putShort((short) message.length);
            out.put(message);
        }
        return out.array();
    }

    /**
     * The most bytes the poster of a tail of v1 may take beside {@code field} (poster_room), so that the tail stays
     * within 12,303 bytes; -1 when there is no field, or the field alone passes that.
     */
    static int posterRoom(@Nullable final byte[] field)
    {
        if (field == null)
        {
            return -1;
        }
        final int room = BeginTail.POSTER_MAX_BYTES - field.length;
        return (room < 0) ? -1 : room;
    }

    /**
     * A BEGIN of v2, its 355 bytes, with {@code field} after them; null when there is no field, or when it would pass
     * the 37,000 bytes of a packet of a file.
     */
    @Nullable
    static byte[] withField(@Nullable final byte[] beginV2, @Nullable final byte[] field)
    {
        if ((beginV2 == null) || (beginV2.length != BEGIN_V2_LENGTH) || (field == null)
            || (beginV2.length + field.length > BEGIN_V2_MAX_BYTES))
        {
            return null;
        }
        final byte[] out = Arrays.copyOf(beginV2, beginV2.length + field.length);
        System.arraycopy(field, 0, out, beginV2.length, field.length);
        return out;
    }
}
