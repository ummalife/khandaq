package com.zoffcc.applications.trifa;

import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * KHANDAQ (task 26): video messages, the round "circles" (docs/VIDEO-MESSAGES.md), ported from the reference
 * tools/video-messages/video_messages.py and checked against its vectors (VideoMessagesVectorsTest). A circle is an MP4
 * file sent as any file is; what makes it a circle travels in the 32-byte id its sender chooses, as the album tag does
 * (MediaAlbum): the Tox file id between two people (Message.ft_id_anchor_hex), the group file's id
 * (GroupMessage.msg_id_hash). The numbers of the contract's "limits" are here and nowhere else in the client.
 */
final class VideoMessages
{
    // ---- the limits (vectors "limits") ----

    /** A circle under a second is not sent. */
    static final long MIN_MS = 1000L;
    /** A recording stops at a minute. */
    static final long MAX_MS = 60000L;
    /** The file is square, this many pixels a side. */
    static final int SIDE_PX = 480;
    static final int FPS = 30;
    /** H.264: the target the encoder is given, and the peak it may reach. */
    static final int VIDEO_KBPS = 1000;
    static final int VIDEO_MAX_KBPS = 1200;
    /** AAC-LC, one channel. */
    static final int AUDIO_KBPS = 64;
    /** 10 MiB: a larger file is an ordinary video. */
    static final long CAP_BYTES = 10485760L;
    /** An encode over the cap is made once more at this target. */
    static final int RETRY_VIDEO_KBPS = 600;
    /** The side a tag may say. */
    static final int TAG_SIDE_MIN = 1;
    static final int TAG_SIDE_MAX = 2160;

    // ---- the tag (section 3) ----

    static final int TAG_BYTES = 32;
    static final int VERSION = 0x01;
    /** "KQV" and the version: the first four bytes of every tag of this version, as hex. */
    static final String TAG_PREFIX_HEX = "4B515601";
    static final int RANDOM_AT = 12;
    static final int RANDOM_BYTES = TAG_BYTES - RANDOM_AT;
    private static final int DURATION_AT = 4;
    private static final int SIDE_AT = 8;
    private static final int[] MAGIC = {0x4B, 0x51, 0x56};

    // ---- the kinds of a file by its name, as every client names them ----

    static final String VOICE_SUFFIX = ".file.m4a";
    static final List<String> VIDEO_EXTENSIONS = Collections.unmodifiableList(
            Arrays.asList("mp4", "mov", "m4v", "webm", "mkv", "3gp", "avi"));
    /** KHANDAQ (12.12.2026, docs/LARGE-FILES.md 11.1): avif too, a photo by its name (its drawing is LargeFileRules'). */
    static final List<String> PHOTO_EXTENSIONS = Collections.unmodifiableList(
            Arrays.asList("jpg", "jpeg", "png", "gif", "heic", "heif", "webp", "avif"));
    /** The name of a circle: "circle_", 8 lower-case hex digits, ".mp4". */
    static final String NAME_PREFIX = "circle_";
    static final String NAME_SUFFIX = ".mp4";

    /** What a file is shown as. */
    enum Kind
    {
        VOICE("voice"),
        VIDEO("video"),
        PHOTO("photo"),
        FILE("file"),
        CIRCLE("circle");

        /** The word of the vectors. */
        final String word;

        Kind(final String word)
        {
            this.word = word;
        }
    }

    /** What happens when a recording ends (vectors "recordings"). */
    enum After
    {
        DROP("drop"),
        SEND("send"),
        PREVIEW("preview");

        final String word;

        After(final String word)
        {
            this.word = word;
        }
    }

    /** What a circle's tag says: its length and its side. */
    static final class Tag
    {
        final int durationMs;
        final int side;

        Tag(final int durationMs, final int side)
        {
            this.durationMs = durationMs;
            this.side = side;
        }
    }

    /** What a client shows for a file: its kind and, for a circle, the length its tag says. */
    static final class Shown
    {
        final Kind kind;
        /** A circle's length in milliseconds, from its tag; -1 for anything else. */
        final int durationMs;

        Shown(final Kind kind, final int durationMs)
        {
            this.kind = kind;
            this.durationMs = durationMs;
        }

        boolean isCircle()
        {
            return kind == Kind.CIRCLE;
        }
    }

    private VideoMessages()
    {
    }

    /**
     * The 32-byte id of a circle: "KQV", version 1, the length in milliseconds (4 bytes, big-endian), the side in pixels
     * (2 bytes, big-endian), flags 0, a byte 0, then 20 random bytes made anew for each circle.
     */
    static byte[] writeTag(final long durationMs, final int side, final byte[] random20)
    {
        if ((durationMs < MIN_MS) || (durationMs > MAX_MS))
        {
            throw new IllegalArgumentException("a circle is 1 s to 60 s long");
        }
        if ((side < TAG_SIDE_MIN) || (side > TAG_SIDE_MAX))
        {
            throw new IllegalArgumentException("a circle's side is 1 to 2160 pixels");
        }
        if ((random20 == null) || (random20.length != RANDOM_BYTES))
        {
            throw new IllegalArgumentException("20 random bytes");
        }
        final byte[] tag = new byte[TAG_BYTES];
        tag[0] = (byte) MAGIC[0];
        tag[1] = (byte) MAGIC[1];
        tag[2] = (byte) MAGIC[2];
        tag[3] = (byte) VERSION;
        final long d = durationMs;
        tag[DURATION_AT] = (byte) (d >>> 24);
        tag[DURATION_AT + 1] = (byte) (d >>> 16);
        tag[DURATION_AT + 2] = (byte) (d >>> 8);
        tag[DURATION_AT + 3] = (byte) d;
        tag[SIDE_AT] = (byte) (side >>> 8);
        tag[SIDE_AT + 1] = (byte) side;
        // Bytes 10 and 11, the flags and the byte after them, stay 0 when sent.
        System.arraycopy(random20, 0, tag, RANDOM_AT, RANDOM_BYTES);
        return tag;
    }

    /** The tag as the 64 upper-case hex the rows keep a file id in. */
    static String writeTagHex(final long durationMs, final int side, final byte[] random20)
    {
        return hex(writeTag(durationMs, side, random20));
    }

    /** A new tag for a circle of this length and side, its 20 random bytes from {@code random}. */
    static String newTagHex(final SecureRandom random, final long durationMs, final int side)
    {
        final byte[] r = new byte[RANDOM_BYTES];
        random.nextBytes(r);
        return writeTagHex(durationMs, side, r);
    }

    /**
     * What an id says: a circle's length and side when its first four bytes are "KQV" 01, the length is 1 s to 60 s and
     * the side 1 to 2160; null for an ordinary id. Bytes 10 and 11 are passed over; a later version is an ordinary id.
     */
    static Tag readTag(final byte[] id)
    {
        if ((id == null) || (id.length != TAG_BYTES) || (u8(id, 0) != MAGIC[0]) || (u8(id, 1) != MAGIC[1])
            || (u8(id, 2) != MAGIC[2]) || (u8(id, 3) != VERSION))
        {
            return null;
        }
        final long duration = ((long) u8(id, DURATION_AT) << 24) | (u8(id, DURATION_AT + 1) << 16)
                              | (u8(id, DURATION_AT + 2) << 8) | u8(id, DURATION_AT + 3);
        final int side = (u8(id, SIDE_AT) << 8) | u8(id, SIDE_AT + 1);
        if ((duration < MIN_MS) || (duration > MAX_MS))
        {
            return null;
        }
        if ((side < TAG_SIDE_MIN) || (side > TAG_SIDE_MAX))
        {
            return null;
        }
        return new Tag((int) duration, side);
    }

    /** The same for an id kept as hex, in either case; null for anything that is not 64 hex digits of a tag. */
    static Tag readTag(final String idHex)
    {
        if ((idHex == null) || (idHex.length() != 2 * TAG_BYTES)
            || !idHex.regionMatches(true, 0, TAG_PREFIX_HEX, 0, TAG_PREFIX_HEX.length()))
        {
            return null;
        }
        return readTag(MediaAlbum.unhex(idHex));
    }

    /** The kind of a file by its name alone, as every client reads it today: voice, video, photo or file. */
    static Kind kindOfName(final String name)
    {
        if (name == null)
        {
            return Kind.FILE;
        }
        // KHANDAQ (14.12.2026): a voice note by the one rule of its name (AutoDownloadPreference.isVoiceNoteName).
        if (AutoDownloadPreference.isVoiceNoteName(name))
        {
            return Kind.VOICE;
        }
        final int dot = name.lastIndexOf('.');
        if (dot <= 0)
        {
            return Kind.FILE;
        }
        final String extension = name.substring(dot + 1).toLowerCase(Locale.ROOT);
        if (VIDEO_EXTENSIONS.contains(extension))
        {
            return Kind.VIDEO;
        }
        return PHOTO_EXTENSIONS.contains(extension) ? Kind.PHOTO : Kind.FILE;
    }

    /**
     * What a client shows for a file: a circle when its id reads as one, its name is a video's by {@link #kindOfName}
     * with the extension "mp4" (any case) and its size is 1 byte to the cap; else what its name says.
     */
    static Shown kindOf(final String name, final long size, final Tag tag)
    {
        final Kind byName = kindOfName(name);
        final boolean mp4 = (byName == Kind.VIDEO)
                            && name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT).equals("mp4");
        if ((tag != null) && mp4 && (size > 0) && (size <= CAP_BYTES))
        {
            return new Shown(Kind.CIRCLE, tag.durationMs);
        }
        return new Shown(byName, -1);
    }

    /** The same with the id as hex. */
    static Shown kindOf(final String name, final long size, final String idHex)
    {
        return kindOf(name, size, readTag(idHex));
    }

    /** The same with the id as bytes. */
    static Shown kindOf(final String name, final long size, final byte[] id)
    {
        return kindOf(name, size, readTag(id));
    }

    /** Whether a file of this name, size and id is shown as a circle. */
    static boolean isCircle(final String name, final long size, final String idHex)
    {
        return kindOf(name, size, idHex).isCircle();
    }

    /**
     * The name a circle is sent under: "circle_" and 8 lower-case hex digits of 4 random bytes, ".mp4"; a client
     * without circles shows this name on its video.
     */
    static String fileName(final byte[] random4)
    {
        if ((random4 == null) || (random4.length != 4))
        {
            throw new IllegalArgumentException("4 random bytes");
        }
        return NAME_PREFIX + hex(random4).toLowerCase(Locale.ROOT) + NAME_SUFFIX;
    }

    /** A new name for a circle, its 4 random bytes from {@code random}. */
    static String newFileName(final SecureRandom random)
    {
        final byte[] r = new byte[4];
        random.nextBytes(r);
        return fileName(r);
    }

    /**
     * What happens when a recording ends (the finger lifted, Stop on a locked one, or the minute reached): under a
     * second it is dropped; a held one is sent; a locked one goes to its preview.
     */
    static After afterRecording(final long elapsedMs, final boolean locked)
    {
        if (elapsedMs < MIN_MS)
        {
            return After.DROP;
        }
        return locked ? After.PREVIEW : After.SEND;
    }

    /** Whether a recording stops by itself: at the minute. */
    static boolean stopsAt(final long elapsedMs)
    {
        return elapsedMs >= MAX_MS;
    }

    /**
     * The bytes of a circle at a bit rate: (video + audio) kbit/s times the length, rounded up; a minute at the target
     * is 7,980,000 bytes, at the peak 9,480,000, both under the cap.
     */
    static long budgetBytes(final long durationMs, final int videoKbps, final int audioKbps)
    {
        final long bits = (long) (videoKbps + audioKbps) * 1000L * durationMs;
        return (bits + 7999L) / 8000L;
    }

    /** The same at the target bit rates. */
    static long budgetBytes(final long durationMs)
    {
        return budgetBytes(durationMs, VIDEO_KBPS, AUDIO_KBPS);
    }

    /** A length as it is shown and said: minutes and seconds, m:ss, the seconds rounded down but at least 0:01. */
    static String lengthText(final long durationMs)
    {
        final long seconds = Math.max(1L, durationMs / 1000L);
        return String.format(Locale.ROOT, "%d:%02d", seconds / 60L, seconds % 60L);
    }

    /** KHANDAQ (task 47, docs/VIDEO-MESSAGES.md section 5): where the cover of a circle is taken, at most this far in. */
    static final long COVER_AT_MS = 1000L;

    /**
     * KHANDAQ (task 47, section 5; the reference's cover_ms, vectors "covers"): the time of a circle's cover, its picture
     * wherever it stands still (the conversation, a reply's quote, the gallery, the poster of a BEGIN): a second in, or
     * its middle when it is shorter than two seconds, as a camera that has only just started gives its first frames
     * dark. Its first frame (0) when the frame there is blank or cannot be read ({@code blank}), and when its length is
     * not known.
     */
    static long coverMs(final long durationMs, final boolean blank)
    {
        if (blank || durationMs <= 0)
        {
            return 0L;
        }
        return Math.min(COVER_AT_MS, durationMs / 2L);
    }

    private static int u8(final byte[] bytes, final int at)
    {
        return bytes[at] & 0xFF;
    }

    static String hex(final byte[] bytes)
    {
        final StringBuilder out = new StringBuilder(bytes.length * 2);
        for (final byte b : bytes)
        {
            out.append(Character.toUpperCase(Character.forDigit((b >> 4) & 0xF, 16)));
            out.append(Character.toUpperCase(Character.forDigit(b & 0xF, 16)));
        }
        return out.toString();
    }
}
