package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.List;

/**
 * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4): the fields of a group BEGIN, after the poster of a tail of v1
 * and after the 355 bytes of a BEGIN of v2, as a member reads them. The first field of type 01 is the caption of the
 * file, or the line of a forward of it. The reference is tools/large-files/build_large_file_vectors.py (fields_at,
 * read_fields, caption_messages, read_caption, caption_rows_ms), checked against its vectors (BeginFieldsTest).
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

    static int at(@Nullable final byte[] begin, final int length)
    {
        return -1;
    }

    static int atTail(@Nullable final byte[] fileId, @Nullable final byte[] name, @Nullable final byte[] tail)
    {
        return -1;
    }

    @Nullable
    static byte[] field(final byte[] data, final int from, final int to, final int type)
    {
        return null;
    }

    @Nullable
    static List<byte[]> captionMessages(@Nullable final byte[] value)
    {
        return null;
    }

    @Nullable
    static Caption ofBegin(@Nullable final byte[] begin, final int length)
    {
        return null;
    }

    @Nullable
    static Caption ofRecordTail(@Nullable final byte[] fileId, @Nullable final byte[] name,
                                @Nullable final byte[] tail)
    {
        return null;
    }

    static long rowMs(final long fileRowMs, final int j)
    {
        return fileRowMs;
    }
}
