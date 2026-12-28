package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayDeque;
import java.util.Arrays;

/**
 * KHANDAQ (task 14, part 2): the rules of docs/LARGE-FILES.md that are numbers, as the reference of
 * tools/large-files says them; LargeFileRulesTest runs them against its vectors, which the other clients run too.
 * No Android here, so that the JVM tests take it as it is.
 */
final class LargeFileRules
{
    /**
     * One cap a client, for a person and for a group, both ways (section 2): TRIFAGlobals keeps it. Both are constants
     * the compiler copies here, so the JVM tests never load TRIFAGlobals.
     */
    static final long CAP_BYTES = TRIFAGlobals.KHANDAQ_MAX_FILE_TRANSFER_BYTES;
    /** What every shipped client takes in a group (section 3): up to it a file goes as v1. */
    static final long V1_GROUP_CAP_BYTES = TRIFAGlobals.KHANDAQ_V1_FILE_TRANSFER_BYTES;
    /** TOX_MAX_NGC_FILE_AND_HEADER_SIZE 37000, less the header of a chunk (48). */
    static final int CHUNK_PAYLOAD = 36_952;
    /**
     * Whether this build sends a group file over 200 MiB, as the v2 offer. On since 0.2.112 (MED-16, section 8): every
     * client takes v2 since release 0.2.102, and an older one shows the notice that comes with it. A build takes v2
     * either way. A constant of the build, not a setting; the desktop's (Air::LargeFiles::groupV2Send) stays off until
     * its own next release.
     */
    static final boolean GROUP_V2_SEND = true;
    /** The largest group file this build sends (groupSendCap): a constant, so TRIFAGlobals can copy it. */
    static final long GROUP_SEND_CAP_BYTES = GROUP_V2_SEND ? CAP_BYTES : V1_GROUP_CAP_BYTES;
    static final long NOTICE_HOLD_MS = 10_000L;
    static final int NACK_REQUESTS = 24;
    static final long NACK_WINDOW_MS = 10L * 60L * 1000L;
    static final int NACK_INDICES = 256;
    static final double RATE_ALPHA = 0.3;
    static final long ETA_AFTER_SECONDS = 3L;
    static final long SPACE_MARGIN_MIN_BYTES = 100_000_000L;
    /** KHANDAQ (task 24, D2, section 3): a send to a group that takes longer than this asks first, with its time. */
    static final long LONG_SEND_ASK_SECONDS = 15L * 60L;

    static final byte VERSION_V2 = 0x02;
    static final byte PKT_BEGIN = 0x12;
    static final byte PKT_CHUNK = 0x13;
    static final byte PKT_REQUEST = 0x14;
    static final int NAME_FIELD = 255;
    static final int NOTICE_HASH_BYTES = 8;
    /** magic, version, id, msgId, flags, name, size, chunkPayload, chunks, sha256, noticeHash. */
    static final int BEGIN_V2_LENGTH = 6 + 1 + 1 + 32 + 4 + NAME_FIELD + 8 + 4 + 4 + 32 + NOTICE_HASH_BYTES;
    private static final byte[] MAGIC = {0x66, 0x77, (byte) 0x88, 0x11, 0x34, 0x35};

    private LargeFileRules()
    {
    }

    enum Verdict
    {
        EMPTY,
        TOO_LARGE,
        /** To a person: it goes. */
        SEND,
        /** To a group, as every client takes it. */
        V1,
        /** To a group, as the v2 offer with the notice for old members. */
        V2
    }

    static Verdict personVerdict(final long sizeBytes)
    {
        if (sizeBytes <= 0L)
        {
            return Verdict.EMPTY;
        }
        return sizeBytes > CAP_BYTES ? Verdict.TOO_LARGE : Verdict.SEND;
    }

    static Verdict groupVerdict(final long sizeBytes)
    {
        if (sizeBytes <= 0L)
        {
            return Verdict.EMPTY;
        }
        if (sizeBytes > CAP_BYTES)
        {
            return Verdict.TOO_LARGE;
        }
        return sizeBytes <= V1_GROUP_CAP_BYTES ? Verdict.V1 : Verdict.V2;
    }

    /** The chunks of a group file of {@code sizeBytes}: 58,116 for 2 GiB. */
    /** The largest group file a build sends: 2 GiB with v2 sending on, 200 MiB, the v1 cap, with it off. */
    static long groupSendCap(final boolean v2Send)
    {
        return v2Send ? CAP_BYTES : V1_GROUP_CAP_BYTES;
    }

    static long chunks(final long sizeBytes)
    {
        return (sizeBytes + CHUNK_PAYLOAD - 1L) / CHUNK_PAYLOAD;
    }

    /**
     * KHANDAQ (task 24, D2, section 3): whether a send to a group that takes {@code seconds} at the pace of the sender
     * ({@link #longSendSeconds}) asks first: when it takes more than 15 minutes, whatever the size of its files.
     */
    static boolean longSendAsks(final long seconds)
    {
        return seconds > LONG_SEND_ASK_SECONDS;
    }

    /**
     * The seconds a send to a group of {@code sizeBytes} in all takes at the pace of the sender (NgcUploadPace): its
     * packets once a member, to {@code members} (at least 1), and once over the relays when one of them is reached
     * over a relay. An estimate: the members and the relays change while it goes.
     */
    static long longSendSeconds(final long sizeBytes, final int members, final boolean relayed)
    {
        final long size = Math.max(0L, sizeBytes);
        long seconds = ceilDiv(size * Math.max(1, members), NgcUploadPace.BYTES_PER_SECOND);
        if (relayed)
        {
            seconds = Math.max(seconds, ceilDiv(size, NgcUploadPace.RELAYED_BYTES_PER_SECOND));
        }
        return seconds;
    }

    private static long ceilDiv(final long a, final long b)
    {
        return (a + b - 1L) / b;
    }

    /** Free space a file of {@code sizeBytes} needs before it is accepted, copied or made smaller. */
    static long freeSpaceNeeded(final long sizeBytes)
    {
        return sizeBytes + Math.max(sizeBytes * 5L / 100L, SPACE_MARGIN_MIN_BYTES);
    }

    /** Percent done: the floor, and never 100 before the last byte. */
    static int percent(final long doneBytes, final long sizeBytes)
    {
        if (sizeBytes <= 0L)
        {
            return 0;
        }
        if (doneBytes >= sizeBytes)
        {
            return 100;
        }
        // done * 100 stays in a long up to 92 PB.
        return (int) Math.min(99L, Math.max(0L, doneBytes) * 100L / sizeBytes);
    }

    /** The words of a time left; {@link Kind} says which, hours and minutes fill it. */
    static final class EtaWords
    {
        enum Kind
        {
            LESS_THAN_MINUTE,
            MINUTES,
            HOURS_MINUTES,
            MORE_THAN_DAY
        }

        final Kind kind;
        final long hours;
        final long minutes;

        private EtaWords(final Kind kind, final long hours, final long minutes)
        {
            this.kind = kind;
            this.hours = hours;
            this.minutes = minutes;
        }
    }

    /** 45 s or less: less than a minute; otherwise whole minutes, rounded half up. */
    static EtaWords etaWords(final long seconds)
    {
        if (seconds <= 45L)
        {
            return new EtaWords(EtaWords.Kind.LESS_THAN_MINUTE, 0L, 0L);
        }
        final long minutes = (seconds + 30L) / 60L;
        if (minutes < 60L)
        {
            return new EtaWords(EtaWords.Kind.MINUTES, 0L, Math.max(1L, minutes));
        }
        if (minutes < 24L * 60L)
        {
            return new EtaWords(EtaWords.Kind.HOURS_MINUTES, minutes / 60L, minutes % 60L);
        }
        return new EtaWords(EtaWords.Kind.MORE_THAN_DAY, 0L, 0L);
    }

    /**
     * Seconds left, or -1 while there is none to show: the first 3 s of a pass, and a speed of 0.
     */
    static long etaSeconds(final long sizeBytes, final long doneBytes, final double bytesPerSecond,
                           final long elapsedSeconds)
    {
        if (elapsedSeconds < ETA_AFTER_SECONDS || bytesPerSecond <= 0.0)
        {
            return -1L;
        }
        return (long) Math.ceil(Math.max(0L, sizeBytes - doneBytes) / bytesPerSecond);
    }

    /**
     * The speed of a transfer: an exponential average of samples a second apart, the first taken as it is. A second
     * with nothing is a sample of 0. One meter a pass: a resume starts a new one.
     */
    static final class RateMeter
    {
        private double rate = -1.0;

        /** The speed after the bytes of one more second. */
        double sample(final long bytesThisSecond)
        {
            rate = (rate < 0.0) ? bytesThisSecond : RATE_ALPHA * bytesThisSecond + (1.0 - RATE_ALPHA) * rate;
            return rate;
        }

        /** The speed so far, 0 before the first sample. */
        double rate()
        {
            return Math.max(0.0, rate);
        }
    }

    /**
     * When a group text whose hash a v2 BEGIN named is shown: -1 when it is hidden (its BEGIN came before it, or
     * within 10 s after it), otherwise 10 s after it came. {@code beginAtMs} is -1 while no BEGIN came.
     */
    static long noticeShownAtMs(final long textAtMs, final long beginAtMs)
    {
        if (beginAtMs >= 0L && beginAtMs <= textAtMs + NOTICE_HOLD_MS)
        {
            return -1L;
        }
        return textAtMs + NOTICE_HOLD_MS;
    }

    /**
     * The REQUESTs one receiver sends for one file: at most 24 in a window of 10 minutes that starts again at each
     * progress, a missing chunk that came. Not for several threads.
     */
    static final class NackWindow
    {
        private final ArrayDeque<Long> sent = new ArrayDeque<>();
        private long windowStartMs = 0L;

        void progress(final long atMs)
        {
            windowStartMs = atMs;
            sent.clear();
        }

        /** Whether a REQUEST may go now; one that may is counted. */
        boolean request(final long atMs)
        {
            while (!sent.isEmpty() && (sent.peekFirst() < windowStartMs || sent.peekFirst() <= atMs - NACK_WINDOW_MS))
            {
                sent.pollFirst();
            }
            if (sent.size() >= NACK_REQUESTS)
            {
                return false;
            }
            sent.addLast(atMs);
            return true;
        }
    }

    /** The first 8 bytes of SHA-256 over the UTF-8 bytes of the notice, exactly as it is sent. */
    static byte[] noticeHash(final String noticeText)
    {
        return Arrays.copyOf(sha256(noticeText.getBytes(StandardCharsets.UTF_8)), NOTICE_HASH_BYTES);
    }

    static byte[] sha256(final byte[] bytes)
    {
        try
        {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        }
        catch (NoSuchAlgorithmException e)
        {
            // Every Java has SHA-256 (java.security.MessageDigest).
            throw new IllegalStateException(e);
        }
    }

    /**
     * A v2 BEGIN (02 12): the layout of v1 with the hash of the whole file and the hash of the notice after it. The
     * name is cut at 255 bytes, as v1 cuts it.
     */
    static byte[] beginV2(final byte[] msgId, final String name, final long sizeBytes, final byte[] fileSha256,
                          final byte[] noticeHash, final int flags)
    {
        final ByteBuffer buf = ByteBuffer.allocate(BEGIN_V2_LENGTH).order(ByteOrder.BIG_ENDIAN);
        buf.put(MAGIC);
        buf.put(VERSION_V2);
        buf.put(PKT_BEGIN);
        buf.put(Arrays.copyOf(msgId, 32));
        buf.putInt(flags);
        final byte[] raw = name.getBytes(StandardCharsets.UTF_8);
        buf.put(Arrays.copyOf(raw, NAME_FIELD));
        buf.putLong(sizeBytes);
        buf.putInt(CHUNK_PAYLOAD);
        buf.putInt((int) chunks(sizeBytes));
        buf.put(Arrays.copyOf(fileSha256, 32));
        buf.put(Arrays.copyOf(noticeHash, NOTICE_HASH_BYTES));
        return buf.array();
    }

    /** A v2 BEGIN as it came. */
    static final class BeginV2
    {
        final byte[] msgId;
        final int flags;
        final String name;
        final long sizeBytes;
        final long chunks;
        final byte[] fileSha256;
        final byte[] noticeHash;

        private BeginV2(final byte[] msgId, final int flags, final String name, final long sizeBytes,
                        final long chunks, final byte[] fileSha256, final byte[] noticeHash)
        {
            this.msgId = msgId;
            this.flags = flags;
            this.name = name;
            this.sizeBytes = sizeBytes;
            this.chunks = chunks;
            this.fileSha256 = fileSha256;
            this.noticeHash = noticeHash;
        }
    }

    /**
     * A v2 BEGIN, or null for a packet that is not one or that the rules refuse: a size of 0 or over the cap, a chunk
     * payload or a number of chunks that does not match its size. Bits of the flags not known are ignored.
     */
    @Nullable
    static BeginV2 parseBeginV2(@Nullable final byte[] data)
    {
        if (data == null || data.length < BEGIN_V2_LENGTH)
        {
            return null;
        }
        for (int i = 0; i < MAGIC.length; i++)
        {
            if (data[i] != MAGIC[i])
            {
                return null;
            }
        }
        if (data[6] != VERSION_V2 || data[7] != PKT_BEGIN)
        {
            return null;
        }
        final ByteBuffer buf = ByteBuffer.wrap(data).order(ByteOrder.BIG_ENDIAN);
        buf.position(8);
        final byte[] msgId = new byte[32];
        buf.get(msgId);
        final int flags = buf.getInt();
        final byte[] nameField = new byte[NAME_FIELD];
        buf.get(nameField);
        final long size = buf.getLong();
        final int chunkPayload = buf.getInt();
        final long chunks = buf.getInt() & 0xffffffffL;
        final byte[] fileSha256 = new byte[32];
        buf.get(fileSha256);
        final byte[] noticeHash = new byte[NOTICE_HASH_BYTES];
        buf.get(noticeHash);
        if (size <= 0L || size > CAP_BYTES || chunkPayload != CHUNK_PAYLOAD || chunks != chunks(size))
        {
            return null;
        }
        int end = 0;
        while (end < NAME_FIELD && nameField[end] != 0)
        {
            end++;
        }
        return new BeginV2(msgId, flags, new String(nameField, 0, end, StandardCharsets.UTF_8), size, chunks,
                           fileSha256, noticeHash);
    }

    // ---- KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): the time a group's file was sent ----

    static final byte VERSION_V1 = 0x01;
    static final byte PKT_SINGLE = 0x11;
    /** Where {@code created} stands in a 01 11 and a 01 12: right after the message id. */
    static final int CREATED_OFFSET = 6 + 1 + 1 + 32;
    /** The header of a 01 11 before the file's bytes: magic, version, id, msgId, created, name. */
    static final int SINGLE_HEADER = CREATED_OFFSET + 4 + NAME_FIELD;
    /** A BEGIN of v1 without the tail of section 11.3: the header, size, chunkPayload, chunks. */
    static final int BEGIN_V1_LENGTH = SINGLE_HEADER + 8 + 4 + 4;
    /** The most seconds {@code created} holds: 7 February 2106. */
    static final long CREATED_MAX = 0xffffffffL;

    /**
     * What a sender writes in {@code created} of every packet that starts a file of a group: the whole seconds of the
     * moment its own row of the file is dated by, {@code sentMs}; 0, no time, before 1970 or past what four bytes hold.
     * A forward is a new row, so it carries the time of the forward (vectors: createdWrite).
     */
    static long createdOf(final long sentMs)
    {
        if (sentMs < 0L || sentMs / 1000L > CREATED_MAX)
        {
            return 0L;
        }
        return sentMs / 1000L;
    }

    /**
     * The time a group's file says it was sent, in milliseconds, 0 for none (vectors: createdRead): the {@code created}
     * of a 01 11 holding one byte of file at least, or of a BEGIN of v1 of its 315 bytes or more. A CHUNK, a REQUEST, a
     * BEGIN of v2, whose offset 40 holds its flags, and a packet cut short say none; so does 0, an older sender's.
     */
    static long createdSentMs(@Nullable final byte[] packet, final int length)
    {
        final int have = (packet == null) ? 0 : Math.min(length, packet.length);
        if (have < 8)
        {
            return 0L;
        }
        for (int i = 0; i < MAGIC.length; i++)
        {
            if (packet[i] != MAGIC[i])
            {
                return 0L;
            }
        }
        final boolean single = (packet[7] == PKT_SINGLE) && (have > SINGLE_HEADER);
        final boolean begin = (packet[7] == PKT_BEGIN) && (have >= BEGIN_V1_LENGTH);
        if ((packet[6] != VERSION_V1) || !(single || begin))
        {
            return 0L;
        }
        final long created = ((packet[CREATED_OFFSET] & 0xffL) << 24) | ((packet[CREATED_OFFSET + 1] & 0xffL) << 16)
                             | ((packet[CREATED_OFFSET + 2] & 0xffL) << 8) | (packet[CREATED_OFFSET + 3] & 0xffL);
        return created * 1000L;
    }

    // ---- KHANDAQ (MED-16, docs/LARGE-FILES.md sections 3 and 5): a member stops a group file it gets ----

    /** The STOP of a group file: a member that gets it says to a member that sends it, to it alone, that it stopped. */
    static final byte PKT_STOP = 0x15;
    /** magic, version, id, msgId: nothing after the id of the file. */
    static final int STOP_LENGTH = 6 + 1 + 1 + 32;

    /** The STOP of the file {@code msgId} (its 32 bytes), in the version of the file (vectors: stopPacket). */
    static byte[] stopPacket(final byte version, final byte[] msgId)
    {
        final byte[] stop = new byte[STOP_LENGTH];
        System.arraycopy(MAGIC, 0, stop, 0, MAGIC.length);
        stop[6] = version;
        stop[7] = PKT_STOP;
        System.arraycopy(msgId, 0, stop, 8, 32);
        return stop;
    }

    /**
     * The id of the file a STOP names, or null for any other packet (vectors: stopParse): exactly 40 bytes as the
     * callback counts them, the magic, version 1 or 2, id 0x15.
     */
    @Nullable
    static byte[] stopFileId(@Nullable final byte[] data, final long length)
    {
        if ((data == null) || (length != STOP_LENGTH) || (length > data.length))
        {
            return null;
        }
        for (int i = 0; i < MAGIC.length; i++)
        {
            if (data[i] != MAGIC[i])
            {
                return null;
            }
        }
        if (((data[6] != VERSION_V1) && (data[6] != VERSION_V2)) || (data[7] != PKT_STOP))
        {
            return null;
        }
        return Arrays.copyOfRange(data, 8, STOP_LENGTH);
    }

    // ---- KHANDAQ (task 24, docs/LARGE-FILES.md section 11): a file of theirs before its bytes, and why one stopped ----

    /** What a file of theirs is before its bytes are here, by its name (vectors: fileKind). */
    enum TheirFileKind
    {
        PHOTO, VIDEO, FILE
    }

    /**
     * KHANDAQ (12.12.2026, section 11.1): an AVIF is a photo only where it can be decoded: Android 12 and later
     * (BitmapFactory reads it there through the phone's AV1 decoder) and only if this phone draws one (decodesAvif);
     * any other shows it as a file with its name, before and after its bytes, never as a box that stays empty.
     */
    static final String AVIF = "avif";

    /**
     * KHANDAQ (12.12.2026, section 11.1): a HEIC or a HEIF is a photo from Android 9 (API 28), where BitmapFactory
     * reads HEIF, and a file with its name before it (Android 8, API 26 and 27), by the rule of AVIF; it was called a
     * photo there too, a box that stayed empty. By the level of the system alone: no probe, as every Android 9 reads
     * it.
     */
    static boolean decodesHeif()
    {
        return decodesHeif(android.os.Build.VERSION.SDK_INT);
    }

    static boolean decodesHeif(final int sdk)
    {
        return sdk >= android.os.Build.VERSION_CODES.P;
    }

    /** "heic" or "heif" for a name of either, by the letters after its last dot in any case; null for any other. */
    @Nullable
    static String heifExtension(@Nullable final String name)
    {
        final String lower = (name == null) ? "" : name.trim().toLowerCase(java.util.Locale.ROOT);
        return lower.endsWith(".heic") ? "heic" : lower.endsWith(".heif") ? "heif" : null;
    }

    /**
     * KHANDAQ (28.12.2026, section 11.1): an SVG is a file on every client, before and after its bytes, as on the
     * desktop: neither the decoders of the system nor Glide draw one. It is one by its name ({@link #svgName}), and by
     * the type a provider or the table of types gives it ({@link #svgType}).
     */
    static final String SVG_TYPE = "image/svg+xml";

    /** Whether the name ends in .svg or .svgz, in any case. */
    static boolean svgName(@Nullable final String name)
    {
        final String lower = (name == null) ? "" : name.trim().toLowerCase(java.util.Locale.ROOT);
        return lower.endsWith(".svg") || lower.endsWith(".svgz");
    }

    /** Whether the type is that of an SVG, with or without its parameters. */
    static boolean svgType(@Nullable final String mime)
    {
        if (mime == null)
        {
            return false;
        }
        final int parameters = mime.indexOf(';');
        return SVG_TYPE.equalsIgnoreCase(((parameters < 0) ? mime : mime.substring(0, parameters)).trim());
    }

    private static final java.util.Set<String> PHOTO_NAMES = new java.util.HashSet<>(
            java.util.Arrays.asList("jpg", "jpeg", "png", "gif", "webp", "heic", "heif", AVIF));
    private static final java.util.Set<String> VIDEO_NAMES = new java.util.HashSet<>(
            java.util.Arrays.asList("mp4", "mov", "m4v", "3gp", "3gpp", "webm", "mkv", "avi"));

    /**
     * An AVIF of 16 by 12 pixels, 10 bits, 4:2:0 (libheif 1.23, heif-enc -A): what this phone is asked to draw once.
     * A phone that draws 10 bits draws the 8 bits of most AVIFs too; one that draws only 8 shows AVIFs as files, a
     * file with its name rather than a box that might stay empty.
     */
    private static final byte[] AVIF_PROBE = {
            0, 0, 0, 28, 102, 116, 121, 112, 97, 118, 105, 102, 0, 0, 0, 0, 109, 105, 102, 49, 97, 118, 105, 102, 109,
            105, 97, 102, 0, 0, 0, -24, 109, 101, 116, 97, 0, 0, 0, 0, 0, 0, 0, 33, 104, 100, 108, 114, 0, 0, 0, 0, 0,
            0, 0, 0, 112, 105, 99, 116, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 34, 105, 108, 111, 99, 0, 0, 0,
            0, 68, 64, 0, 1, 0, 1, 0, 0, 0, 0, 1, 12, 0, 1, 0, 0, 0, 0, 0, 0, 0, 48, 0, 0, 0, 35, 105, 105, 110, 102,
            0, 0, 0, 0, 0, 1, 0, 0, 0, 21, 105, 110, 102, 101, 2, 0, 0, 0, 0, 1, 0, 0, 97, 118, 48, 49, 0, 0, 0, 0, 14,
            112, 105, 116, 109, 0, 0, 0, 0, 0, 1, 0, 0, 0, 104, 105, 112, 114, 112, 0, 0, 0, 73, 105, 112, 99, 111, 0,
            0, 0, 12, 97, 118, 49, 67, -127, 0, 76, 0, 0, 0, 0, 19, 99, 111, 108, 114, 110, 99, 108, 120, 0, 1, 0, 13,
            0, 6, -128, 0, 0, 0, 20, 105, 115, 112, 101, 0, 0, 0, 0, 0, 0, 0, 16, 0, 0, 0, 12, 0, 0, 0, 14, 112, 105,
            120, 105, 0, 0, 0, 0, 1, 10, 0, 0, 0, 23, 105, 112, 109, 97, 0, 0, 0, 0, 0, 0, 0, 1, 0, 1, 4, -127, 2, 3,
            4, 0, 0, 0, 56, 109, 100, 97, 116, 18, 0, 10, 9, 24, 12, -2, -38, -96, 33, -96, -48, -128, 50, 33, 25, 71,
            -121, -122, 33, -119, -90, -102, 102, -128, 65, -128, -66, -48, 67, -126, -57, -45, 30, -97, -97, -85,
            -104, 13, -111, -4, -23, -6, -83, -38, 37, -120, -36};

    /**
     * Whether this phone drew AVIF_PROBE; null until the first AVIF asks. Package-private so tests can set what a
     * phone answers. An Android 12 or later whose AV1 decoder gives no picture (the emulator's, 12.12.2026) says no.
     */
    static volatile Boolean avifDrawn;

    static boolean decodesAvif()
    {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S)
        {
            return false;
        }
        Boolean drawn = avifDrawn;
        if (drawn == null)
        {
            drawn = drawsPicture(AVIF_PROBE);
            avifDrawn = drawn;
        }
        return drawn;
    }

    /** Whether BitmapFactory, which Glide decodes with, gives a picture of these bytes here. */
    static boolean drawsPicture(final byte[] bytes)
    {
        try
        {
            final android.graphics.Bitmap picture = android.graphics.BitmapFactory.decodeByteArray(bytes, 0,
                                                                                                    bytes.length);
            if (picture == null)
            {
                return false;
            }
            final boolean drawn = picture.getWidth() > 0 && picture.getHeight() > 0;
            picture.recycle();
            return drawn;
        }
        catch (Throwable t)
        {
            return false;
        }
    }

    /** By the letters after the last dot of the name, in any case; a name without a dot, or a dot alone, is a file. */
    static TheirFileKind kindBeforeBytes(@Nullable final String name)
    {
        // The phone is asked only for an AVIF: any other name never waits for its decoder.
        final TheirFileKind kind = kindBeforeBytes(name, true);
        if (kind != TheirFileKind.PHOTO)
        {
            return kind;
        }
        if (avifName(name) && !decodesAvif())
        {
            return TheirFileKind.FILE;
        }
        return (heifExtension(name) != null && !decodesHeif()) ? TheirFileKind.FILE : kind;
    }

    private static boolean avifName(@Nullable final String name)
    {
        return name != null && name.trim().toLowerCase(java.util.Locale.ROOT).endsWith("." + AVIF);
    }

    /** As {@link #kindBeforeBytes(String)} on a phone that decodes AVIF ({@code avifDecodes}) or not. */
    static TheirFileKind kindBeforeBytes(@Nullable final String name, final boolean avifDecodes)
    {
        final String trimmed = (name == null) ? "" : name.trim();
        final int dot = trimmed.lastIndexOf('.');
        if (dot <= 0)
        {
            return TheirFileKind.FILE;
        }
        final String ext = trimmed.substring(dot + 1).toLowerCase(java.util.Locale.ROOT);
        if (PHOTO_NAMES.contains(ext))
        {
            return (AVIF.equals(ext) && !avifDecodes) ? TheirFileKind.FILE : TheirFileKind.PHOTO;
        }
        return VIDEO_NAMES.contains(ext) ? TheirFileKind.VIDEO : TheirFileKind.FILE;
    }

    /**
     * The shape of the box a photo or a video stands in before its shape is known, its width and its height: 4 by 3, 16
     * by 9; null for a file.
     */
    @Nullable
    static int[] boxBeforeShape(final TheirFileKind kind)
    {
        return kind == TheirFileKind.PHOTO ? new int[]{4, 3} : kind == TheirFileKind.VIDEO ? new int[]{16, 9} : null;
    }

    /** Why a file of theirs stopped coming, by the first that holds (vectors: stoppedNote). */
    enum StoppedNote
    {
        BY_YOU, APP_CLOSED, SENDER_OFFLINE, SILENCE
    }

    static StoppedNote stoppedNote(final boolean byYou, final boolean appClosed, final boolean senderOnline)
    {
        if (byYou)
        {
            return StoppedNote.BY_YOU;
        }
        if (appClosed)
        {
            return StoppedNote.APP_CLOSED;
        }
        return senderOnline ? StoppedNote.SILENCE : StoppedNote.SENDER_OFFLINE;
    }
}
