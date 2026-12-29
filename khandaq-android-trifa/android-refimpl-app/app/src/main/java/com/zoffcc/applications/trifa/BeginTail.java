package com.zoffcc.applications.trifa;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * KHANDAQ (task 24, D1, docs/LARGE-FILES.md section 11.3): what a group file of v1 in chunks says of itself in the tail
 * of its BEGIN before its bytes come: its kind, the shape of the original, the length of a video and a small poster.
 * Old clients read nothing after the 315 bytes of a BEGIN, so they get the file as before. The reference is
 * tools/large-files/build_large_file_vectors.py (write_tail, read_tail, tail_for, poster_drawn), checked against its
 * vectors (BeginTailTest).
 */
final class BeginTail
{
    /** The bytes of a BEGIN of v1 before its tail. */
    static final int BEGIN_V1_LENGTH = 315;
    /** The bytes of a tail before its poster. */
    static final int HEADER = 15;
    static final int POSTER_MAX_BYTES = 12_288;
    static final int POSTER_MAX_SIDE = 160;
    /** The tails this run keeps, theirs, ours and those of rows that keep a signature, each; the oldest go past it. */
    static final int KEPT = 512;

    static final byte[] FILE_MAGIC = {0x66, 0x77, (byte) 0x88, 0x11, 0x34, 0x35};
    static final byte[] TAIL_MAGIC = {0x4B, 0x51, 0x4D};
    private static final byte[] CIRCLE_MAGIC = {0x4B, 0x51, 0x56, 0x01};
    static final byte TAIL_VERSION = 0x01;
    private static final byte KIND_PHOTO = 0x01;
    private static final byte KIND_VIDEO = 0x02;
    private static final int NAME_FIELD = 255;

    private static final Map<String, Tail> THEIRS = kept();
    private static final Map<String, byte[]> OURS = kept();
    /**
     * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 5): the tails of members' rows that keep
     * their author's signature, by file id and the hash of the tail it covers (signedKey). Only GroupFileTailBook
     * keeps one here, once the hash is checked; no BEGIN of this run takes its place.
     */
    private static final Map<String, Tail> SIGNED = kept();

    private BeginTail()
    {
    }

    /** What a tail says. */
    static final class Tail
    {
        final LargeFileRules.TheirFileKind kind;
        /** The original as it is shown, upright; 0 by 0 when not known. */
        final int width;
        final int height;
        /** The length of a video; 0 when not known, and for a photo. */
        final long durationMs;
        /** A JPEG that passed posterDrawn; null when there is none, or it was dropped. */
        @Nullable
        final byte[] poster;

        Tail(final LargeFileRules.TheirFileKind kind, final int width, final int height, final long durationMs,
             @Nullable final byte[] poster)
        {
            this.kind = kind;
            this.width = width;
            this.height = height;
            this.durationMs = durationMs;
            this.poster = poster;
        }
    }

    /**
     * The tail of a BEGIN of v1; null when it cannot be written (a file, a poster over the cap, a photo with a length,
     * one side without the other).
     */
    @Nullable
    static byte[] write(final LargeFileRules.TheirFileKind kind, final int width, final int height,
                        final long durationMs, @Nullable final byte[] poster)
    {
        final int posterLength = poster == null ? 0 : poster.length;
        if (kind == LargeFileRules.TheirFileKind.FILE || posterLength > POSTER_MAX_BYTES || durationMs < 0
            || durationMs > 0xFFFFFFFFL || (kind == LargeFileRules.TheirFileKind.PHOTO && durationMs != 0))
        {
            return null;
        }
        if ((width == 0) != (height == 0) || width < 0 || height < 0 || width > 0xFFFF || height > 0xFFFF)
        {
            return null;
        }
        final ByteBuffer out = ByteBuffer.allocate(HEADER + posterLength).order(ByteOrder.BIG_ENDIAN);
        out.put(TAIL_MAGIC);
        out.put(TAIL_VERSION);
        out.put(kind == LargeFileRules.TheirFileKind.PHOTO ? KIND_PHOTO : KIND_VIDEO);
        out.putShort((short) width);
        out.putShort((short) height);
        out.putInt((int) durationMs);
        out.putShort((short) posterLength);
        if (poster != null)
        {
            out.put(poster);
        }
        return out.array();
    }

    /**
     * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4): the tail of a BEGIN of v1 with {@code fields} after its
     * poster (write_tail_with_fields); with none, the tail of {@link #write}. A file holds them in a tail of kind 00:
     * no sides, no length and no poster. Null when it cannot be written, by the rules of {@link #write}, or past
     * 12,303 bytes.
     */
    @Nullable
    static byte[] writeWithFields(final LargeFileRules.TheirFileKind kind, final int width, final int height,
                                  final long durationMs, @Nullable final byte[] poster, @Nullable final byte[] fields)
    {
        if (fields == null)
        {
            return write(kind, width, height, durationMs, poster);
        }
        final byte[] head;
        if (kind == LargeFileRules.TheirFileKind.FILE)
        {
            if ((width != 0) || (height != 0) || (durationMs != 0) || ((poster != null) && (poster.length > 0)))
            {
                return null;
            }
            head = new byte[HEADER];
            System.arraycopy(TAIL_MAGIC, 0, head, 0, TAIL_MAGIC.length);
            head[TAIL_MAGIC.length] = TAIL_VERSION;
            head[TAIL_MAGIC.length + 1] = (byte) BeginFields.TAIL_KIND_NONE;
        }
        else
        {
            head = write(kind, width, height, durationMs, poster);
        }
        if ((head == null) || (head.length + fields.length > HEADER + POSTER_MAX_BYTES))
        {
            return null;
        }
        final byte[] tail = Arrays.copyOf(head, head.length + fields.length);
        System.arraycopy(fields, 0, tail, head.length, fields.length);
        return tail;
    }

    /** What the tail of a group BEGIN says (read_tail), the name and the id not looked at; null when nothing. */
    @Nullable
    static Tail read(@Nullable final byte[] begin, final int length)
    {
        if (begin == null || length <= BEGIN_V1_LENGTH || length > begin.length || !startsWith(begin, 0, FILE_MAGIC)
            || begin[6] != 0x01 || begin[7] != NgcGroupFileTransfer.PKT_FILE_BEGIN)
        {
            return null;
        }
        return readAt(begin, BEGIN_V1_LENGTH, length);
    }

    /** What a tail says, read from {@code at} up to {@code length} of {@code data}; null when nothing. */
    @Nullable
    private static Tail readAt(final byte[] data, final int at, final int length)
    {
        final int size = length - at;
        if (size < HEADER || !startsWith(data, at, TAIL_MAGIC) || data[at + 3] != TAIL_VERSION)
        {
            return null;
        }
        final byte kind = data[at + 4];
        if (kind != KIND_PHOTO && kind != KIND_VIDEO)
        {
            return null;
        }
        final ByteBuffer in = ByteBuffer.wrap(data, at + 5, HEADER - 5).order(ByteOrder.BIG_ENDIAN);
        final int width = in.getShort() & 0xFFFF;
        final int height = in.getShort() & 0xFFFF;
        final long durationMs = in.getInt() & 0xFFFFFFFFL;
        final int posterLength = in.getShort() & 0xFFFF;
        if ((width == 0) != (height == 0) || (kind == KIND_PHOTO && durationMs != 0))
        {
            return null;
        }
        if (posterLength > POSTER_MAX_BYTES || HEADER + posterLength > size)
        {
            return null;
        }
        byte[] poster = null;
        if (posterLength > 0)
        {
            final byte[] bytes = Arrays.copyOfRange(data, at + HEADER, at + HEADER + posterLength);
            poster = posterDrawn(bytes) ? bytes : null;
        }
        return new Tail(kind == KIND_PHOTO ? LargeFileRules.TheirFileKind.PHOTO : LargeFileRules.TheirFileKind.VIDEO,
                        width, height, durationMs, poster);
    }

    /**
     * The tail a receiver uses (tail_for): read, kept only when its kind is that of the file's name and, for a circle's
     * id on an .mp4, when it says the circle's length and side; null otherwise, the whole tail ignored.
     */
    @Nullable
    static Tail of(@Nullable final byte[] begin, final int length)
    {
        final Tail tail = read(begin, length);
        if (tail == null)
        {
            return null;
        }
        int end = 44;
        while (end < 44 + NAME_FIELD && begin[end] != 0)
        {
            end++;
        }
        return told(tail, begin, 8, new String(begin, 44, end - 44, StandardCharsets.UTF_8));
    }

    /**
     * KHANDAQ (task 41, DESIGN-ngc-signed-history-sync.md section 12 rule 5): the tail a record of a file (02 53)
     * carries, read as the tail of a BEGIN with the record's file id and name (tail_for); null when it says nothing.
     *
     * @param name the record's name field up to its first zero byte
     */
    @Nullable
    static Tail ofRecord(@Nullable final byte[] fileId, @Nullable final byte[] name, @Nullable final byte[] tail)
    {
        if (fileId == null || fileId.length != 32 || name == null || name.length > NAME_FIELD || tail == null)
        {
            return null;
        }
        final Tail read = readAt(tail, 0, tail.length);
        return (read == null) ? null : told(read, fileId, 0, new String(name, StandardCharsets.UTF_8));
    }

    /** The tail kept when it says the kind of the file's name, and a circle's length and side. */
    @Nullable
    private static Tail told(final Tail tail, final byte[] id, final int idAt, final String name)
    {
        if (tail.kind != LargeFileRules.kindBeforeBytes(name))
        {
            return null;
        }
        if (name.toLowerCase(Locale.ROOT).endsWith(".mp4") && startsWith(id, idAt, CIRCLE_MAGIC))
        {
            final ByteBuffer circleId = ByteBuffer.wrap(id, idAt + 4, 6).order(ByteOrder.BIG_ENDIAN);
            final long lengthMs = circleId.getInt() & 0xFFFFFFFFL;
            final int side = circleId.getShort() & 0xFFFF;
            final boolean circle = lengthMs >= 1000 && lengthMs <= 60_000 && side >= 1 && side <= 2160;
            if (circle && (tail.durationMs != lengthMs || tail.width != side || tail.height != side))
            {
                return null;
            }
        }
        return tail;
    }

    /** Width and height of the first SOF0, SOF1 or SOF2 of a JPEG; null without one. */
    @Nullable
    static int[] jpegSides(@NonNull final byte[] data)
    {
        int i = 2;
        while (i + 9 <= data.length)
        {
            if ((data[i] & 0xFF) != 0xFF)
            {
                return null;
            }
            final int marker = data[i + 1] & 0xFF;
            final int length = ((data[i + 2] & 0xFF) << 8) | (data[i + 3] & 0xFF);
            if (marker == 0xC0 || marker == 0xC1 || marker == 0xC2)
            {
                return new int[]{((data[i + 7] & 0xFF) << 8) | (data[i + 8] & 0xFF),
                                 ((data[i + 5] & 0xFF) << 8) | (data[i + 6] & 0xFF)};
            }
            if (marker == 0xDA)
            {
                return null;
            }
            i += 2 + length;
        }
        return null;
    }

    /**
     * Whether a poster may go to a decoder: its markers only those of a photo of stage 3 (KqPhoto.jpegIsClean), ending
     * with EOI, then its sides 1 to POSTER_MAX_SIDE each. Checked before any decoder sees it.
     */
    static boolean posterDrawn(@Nullable final byte[] data)
    {
        if (data == null || data.length < 4)
        {
            return false;
        }
        final List<String> markers = KqPhoto.jpegMarkers(data);
        if (markers.isEmpty() || !"EOI".equals(markers.get(markers.size() - 1)) || !KqPhoto.jpegIsClean(data))
        {
            return false;
        }
        final int[] sides = jpegSides(data);
        return sides != null && sides[0] >= 1 && sides[1] >= 1 && sides[0] <= POSTER_MAX_SIDE
               && sides[1] <= POSTER_MAX_SIDE;
    }

    /** Keeps the tail of a BEGIN of theirs for its entry, by the file id in hex; a null tail keeps nothing. */
    static void keep(@Nullable final String fileId, @Nullable final Tail tail)
    {
        if (fileId == null || tail == null)
        {
            return;
        }
        synchronized (THEIRS)
        {
            THEIRS.put(fileId.toLowerCase(Locale.ROOT), tail);
        }
    }

    @Nullable
    static Tail theirs(@Nullable final String fileId)
    {
        if (fileId == null)
        {
            return null;
        }
        synchronized (THEIRS)
        {
            return THEIRS.get(fileId.toLowerCase(Locale.ROOT));
        }
    }

    /**
     * KHANDAQ (GRP-28, rule 5): keeps the tail of a member's row whose SHA-256 is {@code tailSha256Hex}, the hash of
     * its tail the row keeps: the one its author's signature covers, or the one a record that proved nothing said
     * (GroupFileTailBook checked it).
     */
    static void keepSigned(@Nullable final String fileId, @Nullable final String tailSha256Hex,
                           @Nullable final Tail tail)
    {
        final String key = signedKey(fileId, tailSha256Hex);
        if (key == null || tail == null)
        {
            return;
        }
        synchronized (SIGNED)
        {
            SIGNED.put(key, tail);
        }
    }

    /** The tail kept of a row that keeps a signature over the tail of {@code tailSha256Hex}, or null. */
    @Nullable
    static Tail signed(@Nullable final String fileId, @Nullable final String tailSha256Hex)
    {
        final String key = signedKey(fileId, tailSha256Hex);
        if (key == null)
        {
            return null;
        }
        synchronized (SIGNED)
        {
            return SIGNED.get(key);
        }
    }

    /**
     * KHANDAQ (GRP-28, rule 5): the tail the entry of a member's file is drawn with before its bytes. A row that
     * keeps a hash of its tail ({@code signedTailSha256Hex}: the one its author's signature covers, or the one a
     * record that proved nothing said) only with a tail of that hash (signed), never with the tail of a BEGIN of this
     * run, whoever sent it; none while it keeps none. Any other row with the tail the BEGIN or the record of its file
     * brought (theirs).
     */
    @Nullable
    static Tail drawn(@Nullable final String fileId, @Nullable final String signedTailSha256Hex)
    {
        if (signedTailSha256Hex == null || signedTailSha256Hex.isEmpty())
        {
            return theirs(fileId);
        }
        return signed(fileId, signedTailSha256Hex);
    }

    @Nullable
    private static String signedKey(@Nullable final String fileId, @Nullable final String tailSha256Hex)
    {
        if (fileId == null || tailSha256Hex == null || tailSha256Hex.isEmpty())
        {
            return null;
        }
        return fileId.toLowerCase(Locale.ROOT) + '|' + tailSha256Hex.toLowerCase(Locale.ROOT);
    }

    /** Keeps the tail of one of ours, as its BEGIN carries it; an empty array says none could be made. */
    static void keepOurs(@Nullable final String fileId, @NonNull final byte[] tail)
    {
        if (fileId == null)
        {
            return;
        }
        synchronized (OURS)
        {
            OURS.put(fileId.toLowerCase(Locale.ROOT), tail);
        }
    }

    /** The tail of one of ours; null when none was made yet, empty when none could be. */
    @Nullable
    static byte[] ours(@Nullable final String fileId)
    {
        if (fileId == null)
        {
            return null;
        }
        synchronized (OURS)
        {
            return OURS.get(fileId.toLowerCase(Locale.ROOT));
        }
    }

    /**
     * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 5): a new session, after a profile switch or
     * a restart of the service in this process, forgets every tail the last one kept, theirs, ours and those of rows
     * that keep a signature, as on iOS (OCTBeginTail forgetAll): no tail of another profile's file is drawn here, and
     * one of ours is made again from its file when it is offered.
     */
    static void forgetAll()
    {
        synchronized (THEIRS)
        {
            THEIRS.clear();
        }
        synchronized (OURS)
        {
            OURS.clear();
        }
        synchronized (SIGNED)
        {
            SIGNED.clear();
        }
    }

    static boolean startsWith(final byte[] data, final int at, final byte[] prefix)
    {
        if (data.length < at + prefix.length)
        {
            return false;
        }
        for (int i = 0; i < prefix.length; i++)
        {
            if (data[at + i] != prefix[i])
            {
                return false;
            }
        }
        return true;
    }

    private static <V> Map<String, V> kept()
    {
        return new LinkedHashMap<String, V>(64, 0.75f, false)
        {
            @Override
            protected boolean removeEldestEntry(final Map.Entry<String, V> eldest)
            {
                return size() > KEPT;
            }
        };
    }
}
