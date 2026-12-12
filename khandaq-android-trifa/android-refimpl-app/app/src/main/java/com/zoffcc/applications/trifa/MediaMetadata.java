package com.zoffcc.applications.trifa;

import java.io.Closeable;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.zip.CRC32;

/**
 * KHANDAQ (MED-25, MED-26, docs/MEDIA-METADATA.md version 2): what a photo or a video sent as media keeps. A port of
 * the reference, tools/media-metadata/build_media_metadata_vectors.py, rule for rule, tested by its vectors
 * (MediaMetadataVectorsTest): the kind by the first bytes (section 2), JPEG, PNG, GIF and WebP cleaned by their
 * segments and chunks without decoding (sections 3.1 to 3.4), MP4, QuickTime, HEIF and AVIF cleaned in place (section
 * 3.5; a HEIF or an AVIF keeps only the picture it shows, section 3.5.1), clean meaning that cleaning changes nothing
 * (section 5), and a file that cannot be walked said to be so (section 6, {@link Unreadable}).
 * <p>
 * Every walk reads a {@link Source}, so a video of 2 GB is cleaned without being read into memory: a picture is
 * written again from the ranges of its source that stay ({@link #cleanFile}), a video takes a few patches where it
 * lies. Nothing here touches Android, so the JVM tests run it as the phone does.
 */
final class MediaMetadata
{
    private MediaMetadata()
    {
    }

    /** The kinds of section 2. */
    enum Kind
    {
        JPEG, PNG, GIF, WEBP, BMFF, OTHER
    }

    /**
     * The structure of a file cannot be walked: the client cleans it by another way or does not send it as media
     * (section 6 of the contract).
     */
    static final class Unreadable extends Exception
    {
        Unreadable(final String why)
        {
            super(why);
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Bytes to read
    // ---------------------------------------------------------------------------------------------------------------

    /** The bytes of a file, read where they lie. */
    interface Source
    {
        long length();

        /** The byte at {@code at}, 0 to 255; {@code at} lies within the length. */
        int u8(long at) throws IOException;

        /** {@code length} bytes from {@code at}, all within the length. */
        void read(long at, byte[] into, int offset, int length) throws IOException;
    }

    static Source of(final byte[] data)
    {
        return new Source()
        {
            @Override
            public long length()
            {
                return data.length;
            }

            @Override
            public int u8(final long at)
            {
                return data[(int) at] & 0xFF;
            }

            @Override
            public void read(final long at, final byte[] into, final int offset, final int length)
            {
                System.arraycopy(data, (int) at, into, offset, length);
            }
        };
    }

    /** A file read through a window of 64 KiB. */
    static final class FileSource implements Source, Closeable
    {
        private static final int WINDOW = 64 * 1024;
        private final RandomAccessFile file;
        private final long length;
        private final byte[] window = new byte[WINDOW];
        private long windowAt = -1L;
        private int windowLength;

        FileSource(final File path) throws IOException
        {
            file = new RandomAccessFile(path, "r");
            length = file.length();
        }

        @Override
        public long length()
        {
            return length;
        }

        @Override
        public int u8(final long at) throws IOException
        {
            if ((at < 0L) || (at >= length))
            {
                // As an array would: a walk that reads past the file is one that cannot be made (Unreadable).
                throw new IndexOutOfBoundsException("past the end");
            }
            if ((windowAt < 0L) || (at < windowAt) || (at >= windowAt + windowLength))
            {
                fill(at);
            }
            return window[(int) (at - windowAt)] & 0xFF;
        }

        private void fill(final long at) throws IOException
        {
            file.seek(at);
            final int want = (int) Math.min(WINDOW, length - at);
            file.readFully(window, 0, want);
            windowAt = at;
            windowLength = want;
        }

        @Override
        public void read(final long at, final byte[] into, final int offset, final int length) throws IOException
        {
            if ((at < 0L) || (length < 0) || (at + length > this.length))
            {
                throw new IndexOutOfBoundsException("past the end");
            }
            file.seek(at);
            file.readFully(into, offset, length);
        }

        @Override
        public void close() throws IOException
        {
            file.close();
        }
    }

    private static int u16(final Source s, final long at) throws IOException
    {
        return (s.u8(at) << 8) | s.u8(at + 1);
    }

    private static long u32(final Source s, final long at) throws IOException
    {
        return ((long) s.u8(at) << 24) | ((long) s.u8(at + 1) << 16) | ((long) s.u8(at + 2) << 8) | s.u8(at + 3);
    }

    private static long u32le(final Source s, final long at) throws IOException
    {
        return ((long) s.u8(at + 3) << 24) | ((long) s.u8(at + 2) << 16) | ((long) s.u8(at + 1) << 8) | s.u8(at);
    }

    private static long u64(final Source s, final long at) throws IOException
    {
        return (u32(s, at) << 32) | u32(s, at + 4);
    }

    private static byte[] bytes(final Source s, final long at, final int length) throws IOException
    {
        final byte[] out = new byte[length];
        s.read(at, out, 0, length);
        return out;
    }

    private static boolean startsWith(final Source s, final long at, final long end, final byte[] prefix)
            throws IOException
    {
        if (end - at < prefix.length)
        {
            return false;
        }
        for (int k = 0; k < prefix.length; k++)
        {
            if (s.u8(at + k) != (prefix[k] & 0xFF))
            {
                return false;
            }
        }
        return true;
    }

    private static byte[] ascii(final String text)
    {
        return text.getBytes(StandardCharsets.ISO_8859_1);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // What a picture is written from: ranges of its source and bytes written anew, in order
    // ---------------------------------------------------------------------------------------------------------------

    /** A piece of a picture as it goes: the bytes {@code from} to {@code to} of its source, or {@code bytes}. */
    static final class Piece
    {
        final long from;
        final long to;
        final byte[] bytes;

        private Piece(final long from, final long to, final byte[] bytes)
        {
            this.from = from;
            this.to = to;
            this.bytes = bytes;
        }

        static Piece range(final long from, final long to)
        {
            return new Piece(from, to, null);
        }

        static Piece written(final byte[] bytes)
        {
            return new Piece(0L, 0L, bytes);
        }

        long length()
        {
            return (bytes != null) ? bytes.length : to - from;
        }
    }

    /** A video's change in place: {@code bytes} at {@code at}, or {@code zeros} zero bytes there. */
    static final class Patch
    {
        final long at;
        final byte[] bytes;
        final long zeros;

        Patch(final long at, final byte[] bytes, final long zeros)
        {
            this.at = at;
            this.bytes = bytes;
            this.zeros = zeros;
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // The orientation, the one tag that stays (section 3)
    // ---------------------------------------------------------------------------------------------------------------

    static final int TAG_ORIENTATION = 0x0112;

    /**
     * The orientation a TIFF structure (the body of an Exif) says in its first directory: 1 to 8, and 1 for anything
     * else (no tag, another type or count, a value out of range, a structure that cannot be read).
     */
    static int tiffOrientation(final byte[] tiff)
    {
        if (tiff.length < 8)
        {
            return 1;
        }
        final boolean little;
        if ((tiff[0] == 'I') && (tiff[1] == 'I'))
        {
            little = true;
        }
        else if ((tiff[0] == 'M') && (tiff[1] == 'M'))
        {
            little = false;
        }
        else
        {
            return 1;
        }
        if (tiffU16(tiff, 2, little) != 42)
        {
            return 1;
        }
        final long ifd = tiffU32(tiff, 4, little);
        if ((ifd < 8) || (ifd + 2 > tiff.length))
        {
            return 1;
        }
        final int count = tiffU16(tiff, (int) ifd, little);
        for (int k = 0; k < count; k++)
        {
            final long entry = ifd + 2 + 12L * k;
            if (entry + 12 > tiff.length)
            {
                return 1;
            }
            final int at = (int) entry;
            if (tiffU16(tiff, at, little) == TAG_ORIENTATION)
            {
                if ((tiffU16(tiff, at + 2, little) != 3) || (tiffU32(tiff, at + 4, little) != 1))
                {
                    return 1;
                }
                final int value = tiffU16(tiff, at + 8, little);
                return ((value >= 1) && (value <= 8)) ? value : 1;
            }
        }
        return 1;
    }

    private static int tiffU16(final byte[] b, final int at, final boolean little)
    {
        final int x = b[at] & 0xFF;
        final int y = b[at + 1] & 0xFF;
        return little ? (y << 8) | x : (x << 8) | y;
    }

    private static long tiffU32(final byte[] b, final int at, final boolean little)
    {
        long value = 0L;
        for (int k = 0; k < 4; k++)
        {
            value = (value << 8) | (b[little ? at + 3 - k : at + k] & 0xFF);
        }
        return value;
    }

    /** The TIFF structure a client writes for an orientation other than 1: big-endian, one directory, one entry. */
    static byte[] orientationTiff(final int orientation)
    {
        return new byte[]{'M', 'M', 0, 0x2a, 0, 0, 0, 8, 0, 1, 0x01, 0x12, 0, 3, 0, 0, 0, 1, 0, (byte) orientation, 0,
                          0, 0, 0, 0, 0};
    }

    // ---------------------------------------------------------------------------------------------------------------
    // JPEG (section 3.1)
    // ---------------------------------------------------------------------------------------------------------------

    private static final int SOI = 0xD8;
    private static final int EOI = 0xD9;
    private static final int SOS = 0xDA;
    private static final byte[] EXIF_ID = {'E', 'x', 'i', 'f', 0, 0};
    private static final byte[] JFIF_ID = {'J', 'F', 'I', 'F', 0};
    private static final byte[] ICC_ID = ascii("ICC_PROFILE\0");
    private static final byte[] ADOBE_ID = ascii("Adobe");

    private static boolean isSof(final int marker)
    {
        return (marker >= 0xC0) && (marker <= 0xCF) && (marker != 0xC4) && (marker != 0xC8) && (marker != 0xCC);
    }

    /** One segment of a JPEG: from the 0xFF of its marker (fill bytes before it are no part of anything) to its end. */
    private static final class Segment
    {
        final int marker;
        final long start;
        final long end;

        Segment(final int marker, final long start, final long end)
        {
            this.marker = marker;
            this.start = start;
            this.end = end;
        }
    }

    /**
     * The segments of the first picture of a JPEG, SOI to EOI; an SOS ends where its entropy-coded data does. Unreadable
     * when the file is not a whole JPEG with a frame and a scan.
     */
    private static List<Segment> jpegFrame(final Source s) throws IOException, Unreadable
    {
        final long n = s.length();
        if ((n < 4) || (s.u8(0) != 0xFF) || (s.u8(1) != SOI))
        {
            throw new Unreadable("not a JPEG");
        }
        final List<Segment> out = new ArrayList<>();
        out.add(new Segment(SOI, 0, 2));
        long i = 2;
        boolean frame = false;
        boolean scan = false;
        while (true)
        {
            if ((i >= n) || (s.u8(i) != 0xFF))
            {
                throw new Unreadable("no marker");
            }
            while ((i + 1 < n) && (s.u8(i + 1) == 0xFF))
            {
                i++;
            }
            if (i + 1 >= n)
            {
                throw new Unreadable("cut after a marker's 0xFF");
            }
            final int marker = s.u8(i + 1);
            if (marker == EOI)
            {
                if (!(frame && scan))
                {
                    throw new Unreadable("no frame or no scan before EOI");
                }
                out.add(new Segment(EOI, i, i + 2));
                return out;
            }
            if ((marker == 0x00) || (marker == 0x01) || (marker == SOI) || ((marker >= 0xD0) && (marker <= 0xD7)))
            {
                throw new Unreadable("marker out of place");
            }
            if (i + 4 > n)
            {
                throw new Unreadable("cut in a segment's length");
            }
            final int length = u16(s, i + 2);
            final long end = i + 2 + length;
            if ((length < 2) || (end > n))
            {
                throw new Unreadable("segment goes past the end");
            }
            if (marker == SOS)
            {
                scan = true;
                long j = end;
                while (true)
                {
                    if (j + 1 >= n)
                    {
                        throw new Unreadable("cut in a scan");
                    }
                    final int b = s.u8(j);
                    if (b == 0xFF)
                    {
                        final int next = s.u8(j + 1);
                        if (!((next == 0x00) || ((next >= 0xD0) && (next <= 0xD7))))
                        {
                            break;
                        }
                        j += 2;
                    }
                    else
                    {
                        j += 1;
                    }
                }
                out.add(new Segment(SOS, i, j));
                i = j;
                continue;
            }
            if (isSof(marker))
            {
                frame = true;
            }
            out.add(new Segment(marker, i, end));
            i = end;
        }
    }

    private static boolean isMetadataMarker(final int marker)
    {
        return ((marker >= 0xE0) && (marker <= 0xEF)) || (marker == 0xFE);
    }

    private static byte[] segment(final int marker, final byte[] payload)
    {
        final byte[] out = new byte[4 + payload.length];
        out[0] = (byte) 0xFF;
        out[1] = (byte) marker;
        out[2] = (byte) ((2 + payload.length) >> 8);
        out[3] = (byte) (2 + payload.length);
        System.arraycopy(payload, 0, out, 4, payload.length);
        return out;
    }

    private static byte[] concat(final byte[] a, final byte[] b)
    {
        final byte[] out = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    /** The Exif APP1 a client writes for an orientation other than 1. */
    static byte[] jpegExifSegment(final int orientation)
    {
        return segment(0xE1, concat(EXIF_ID, orientationTiff(orientation)));
    }

    /**
     * A JPEG as it may go (section 3.1): SOI; the first JFIF APP0 without a thumbnail; an Exif APP1 with the orientation
     * alone when the first Exif says one other than 1; then, in their order, every segment of the first picture but the
     * APPn and COM segments, except the ICC profile and Adobe, which stay as they are; then EOI, and nothing after it.
     */
    static List<Piece> jpegPieces(final Source s) throws IOException, Unreadable
    {
        final List<Segment> segments = jpegFrame(s);
        Integer orientation = null;
        Piece jfif = null;
        final List<Piece> rest = new ArrayList<>();
        for (int k = 1; k < segments.size(); k++)
        {
            final Segment seg = segments.get(k);
            final long payload = seg.start + 4;
            final boolean app = isMetadataMarker(seg.marker) && (seg.marker != 0xFE);
            final boolean isExif = (seg.marker == 0xE1) && startsWith(s, payload, seg.end, EXIF_ID);
            final boolean isJfif = (seg.marker == 0xE0) && startsWith(s, payload, seg.end, JFIF_ID);
            if (isExif && (orientation == null))
            {
                final long at = payload + EXIF_ID.length;
                orientation = tiffOrientation(bytes(s, at, (int) Math.min(Integer.MAX_VALUE, seg.end - at)));
            }
            if (isJfif)
            {
                if (jfif == null)
                {
                    jfif = jfifKept(s, seg);
                }
                continue;
            }
            final boolean kept = app && (((seg.marker == 0xE2) && startsWith(s, payload, seg.end, ICC_ID))
                                         || ((seg.marker == 0xEE) && startsWith(s, payload, seg.end, ADOBE_ID)));
            if (!isMetadataMarker(seg.marker) || kept)
            {
                rest.add(Piece.range(seg.start, seg.end));
            }
        }
        final int turn = (orientation == null) ? 1 : orientation;
        final List<Piece> out = new ArrayList<>();
        out.add(Piece.written(new byte[]{(byte) 0xFF, (byte) SOI}));
        if (jfif != null)
        {
            out.add(jfif);
        }
        if (turn != 1)
        {
            out.add(Piece.written(jpegExifSegment(turn)));
        }
        out.addAll(rest);
        return out;
    }

    /**
     * The JFIF APP0 as it goes: as it is without a thumbnail, its first 12 payload bytes and two zero sides with one,
     * nothing when it is too short to be a JFIF.
     */
    private static Piece jfifKept(final Source s, final Segment seg) throws IOException
    {
        final long length = seg.end - seg.start - 4;
        if (length < 14)
        {
            return Piece.written(new byte[0]);
        }
        final byte[] plain = Arrays.copyOf(bytes(s, seg.start + 4, 12), 14);
        if ((length == 14) && (s.u8(seg.start + 4 + 12) == 0) && (s.u8(seg.start + 4 + 13) == 0))
        {
            return Piece.range(seg.start, seg.end);
        }
        return Piece.written(segment(0xE0, plain));
    }

    // ---------------------------------------------------------------------------------------------------------------
    // PNG (section 3.2)
    // ---------------------------------------------------------------------------------------------------------------

    private static final byte[] PNG_SIGNATURE = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'};
    /** What draws the picture; every other chunk goes (tEXt, zTXt, iTXt, eXIf, tIME, private ones). */
    static final List<String> PNG_KEPT = Arrays.asList(
            "IHDR", "PLTE", "IDAT", "IEND", "tRNS", "cHRM", "gAMA", "iCCP", "sBIT", "sRGB", "cICP", "mDCV", "cLLI",
            "mDCv", "cLLi", "bKGD", "pHYs", "sPLT", "hIST", "acTL", "fcTL", "fdAT");

    private static boolean isAsciiLetter(final int b)
    {
        return ((b >= 'A') && (b <= 'Z')) || ((b >= 'a') && (b <= 'z'));
    }

    /**
     * A PNG as it may go (section 3.2): the signature, IHDR, an eXIf with the orientation alone when the first eXIf says
     * one other than 1, then the chunks of PNG_KEPT in their order, to IEND, nothing after it.
     */
    static List<Piece> pngPieces(final Source s) throws IOException, Unreadable
    {
        final long n = s.length();
        if (!startsWith(s, 0, n, PNG_SIGNATURE))
        {
            throw new Unreadable("not a PNG");
        }
        final List<Piece> kept = new ArrayList<>();
        Integer orientation = null;
        long i = PNG_SIGNATURE.length;
        boolean first = true;
        while (true)
        {
            if (i + 12 > n)
            {
                throw new Unreadable("cut before IEND");
            }
            final long length = u32(s, i);
            final long end = i + 12 + length;
            final byte[] type = bytes(s, i + 4, 4);
            boolean letters = true;
            for (final byte b : type)
            {
                letters &= isAsciiLetter(b & 0xFF);
            }
            if ((end > n) || !letters)
            {
                throw new Unreadable("a chunk goes past the end or has no name");
            }
            final String kind = new String(type, StandardCharsets.ISO_8859_1);
            if (first && !"IHDR".equals(kind))
            {
                throw new Unreadable("IHDR is not first");
            }
            first = false;
            if ("eXIf".equals(kind) && (orientation == null))
            {
                orientation = tiffOrientation(bytes(s, i + 8, (int) Math.min(Integer.MAX_VALUE, length)));
            }
            if (PNG_KEPT.contains(kind))
            {
                kept.add(Piece.range(i, end));
            }
            if ("IEND".equals(kind))
            {
                break;
            }
            i = end;
        }
        final int turn = (orientation == null) ? 1 : orientation;
        final List<Piece> out = new ArrayList<>();
        out.add(Piece.written(PNG_SIGNATURE));
        out.add(kept.get(0));
        if (turn != 1)
        {
            out.add(Piece.written(pngChunk("eXIf", orientationTiff(turn))));
        }
        out.addAll(kept.subList(1, kept.size()));
        return out;
    }

    static byte[] pngChunk(final String kind, final byte[] body)
    {
        final byte[] type = ascii(kind);
        final byte[] out = new byte[12 + body.length];
        out[0] = (byte) (body.length >>> 24);
        out[1] = (byte) (body.length >>> 16);
        out[2] = (byte) (body.length >>> 8);
        out[3] = (byte) body.length;
        System.arraycopy(type, 0, out, 4, 4);
        System.arraycopy(body, 0, out, 8, body.length);
        final CRC32 crc = new CRC32();
        crc.update(type);
        crc.update(body);
        final long value = crc.getValue();
        out[8 + body.length] = (byte) (value >>> 24);
        out[9 + body.length] = (byte) (value >>> 16);
        out[10 + body.length] = (byte) (value >>> 8);
        out[11 + body.length] = (byte) value;
        return out;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // GIF (section 3.3)
    // ---------------------------------------------------------------------------------------------------------------

    /** How often it loops, and its colour profile. */
    private static final List<String> GIF_KEPT_APPS = Arrays.asList("NETSCAPE2.0", "ANIMEXTS1.0", "ICCRGBG1012");

    private static long gifColours(final int flags)
    {
        return ((flags & 0x80) != 0) ? 3L * (1L << ((flags & 7) + 1)) : 0L;
    }

    private static long gifBlocks(final Source s, long j) throws IOException, Unreadable
    {
        final long n = s.length();
        while (true)
        {
            if (j >= n)
            {
                throw new Unreadable("cut in data sub-blocks");
            }
            final int size = s.u8(j);
            j += 1 + size;
            if (size == 0)
            {
                return j;
            }
        }
    }

    /**
     * A GIF as it may go (section 3.3): its header, screen and colours, its pictures, the graphic control and plain text
     * extensions, the application extensions of GIF_KEPT_APPS; no comment, no other application extension (XMP among
     * them), nothing after the trailer.
     */
    static List<Piece> gifPieces(final Source s) throws IOException, Unreadable
    {
        final long n = s.length();
        final boolean header = startsWith(s, 0, n, ascii("GIF87a")) || startsWith(s, 0, n, ascii("GIF89a"));
        if (!header || (n < 13))
        {
            throw new Unreadable("not a GIF");
        }
        long i = 13 + gifColours(s.u8(10));
        final List<Piece> out = new ArrayList<>();
        out.add(Piece.range(0, Math.min(i, n)));
        while (true)
        {
            if (i >= n)
            {
                throw new Unreadable("no trailer");
            }
            final int block = s.u8(i);
            final long j;
            if (block == 0x3B)
            {
                out.add(Piece.written(new byte[]{0x3B}));
                return out;
            }
            if (block == 0x2C)
            {
                if (i + 11 > n)
                {
                    throw new Unreadable("cut in an image descriptor");
                }
                j = gifBlocks(s, i + 10 + gifColours(s.u8(i + 9)) + 1);
                out.add(Piece.range(i, j));
            }
            else if (block == 0x21)
            {
                if (i + 2 > n)
                {
                    throw new Unreadable("cut in an extension");
                }
                final int label = s.u8(i + 1);
                j = gifBlocks(s, i + 2);
                String app = null;
                if ((label == 0xFF) && (s.u8(i + 2) == 11))
                {
                    app = new String(bytes(s, i + 3, 11), StandardCharsets.ISO_8859_1);
                }
                if ((label == 0xF9) || (label == 0x01) || ((app != null) && GIF_KEPT_APPS.contains(app)))
                {
                    out.add(Piece.range(i, j));
                }
            }
            else
            {
                throw new Unreadable("an unknown block");
            }
            i = j;
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // WebP (section 3.4)
    // ---------------------------------------------------------------------------------------------------------------

    private static final List<String> WEBP_KEPT = Arrays.asList("VP8 ", "VP8L", "VP8X", "ANIM", "ANMF", "ALPH",
                                                                "ICCP");
    static final int VP8X_EXIF_AND_XMP = 0x08 | 0x04;

    /**
     * A WebP as it may go (section 3.4): the chunks of WEBP_KEPT in their order, the flags of EXIF and XMP cleared in
     * VP8X, the size of the RIFF counted again, nothing after it.
     */
    static List<Piece> webpPieces(final Source s) throws IOException, Unreadable
    {
        final long n = s.length();
        if ((n < 12) || !startsWith(s, 0, n, ascii("RIFF")) || !startsWith(s, 8, n, ascii("WEBP")))
        {
            throw new Unreadable("not a WebP");
        }
        final long end = 8 + u32le(s, 4);
        if ((end > n) || (end < 12))
        {
            throw new Unreadable("RIFF size past the end");
        }
        final List<Piece> kept = new ArrayList<>();
        long body = 4;
        long i = 12;
        while (i < end)
        {
            if (i + 8 > end)
            {
                throw new Unreadable("cut in a chunk header");
            }
            final long size = u32le(s, i + 4);
            final long j = i + 8 + size + (size & 1);
            if (j > end)
            {
                throw new Unreadable("a chunk goes past the RIFF");
            }
            final String fourcc = new String(bytes(s, i, 4), StandardCharsets.ISO_8859_1);
            if (WEBP_KEPT.contains(fourcc))
            {
                if ("VP8X".equals(fourcc) && (size >= 1))
                {
                    kept.add(Piece.range(i, i + 8));
                    kept.add(Piece.written(new byte[]{(byte) (s.u8(i + 8) & ~VP8X_EXIF_AND_XMP & 0xFF)}));
                    kept.add(Piece.range(i + 9, j));
                }
                else
                {
                    kept.add(Piece.range(i, j));
                }
                body += j - i;
            }
            i = j;
        }
        if (body > 0xFFFFFFFFL)
        {
            throw new Unreadable("RIFF too large");
        }
        final List<Piece> out = new ArrayList<>();
        out.add(Piece.written(new byte[]{'R', 'I', 'F', 'F', (byte) body, (byte) (body >>> 8), (byte) (body >>> 16),
                                         (byte) (body >>> 24), 'W', 'E', 'B', 'P'}));
        out.addAll(kept);
        return out;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // MP4, QuickTime, 3GP, HEIF and AVIF: ISO base media files, cleaned in place (section 3.5)
    // ---------------------------------------------------------------------------------------------------------------

    private static final List<String> BMFF_FIRST = Arrays.asList("ftyp", "moov", "mdat", "wide", "free", "skip");
    private static final List<String> MOVIE_CONTAINERS = Arrays.asList("trak", "mdia", "minf", "stbl", "edts", "dinf",
                                                                       "mvex", "moof", "traf");
    /** In the movie, a track, a fragment. */
    static final List<String> BLANKED = Arrays.asList("udta", "meta", "uuid");
    /**
     * At the top; a top-level meta is blanked unless it is a picture's. mpvd: the video of a motion photo in a HEIF or an
     * AVIF (Google's Motion Photo format), which goes as the video after a JPEG's EOI goes.
     */
    static final List<String> BLANKED_TOP = Arrays.asList("udta", "uuid", "prft", "mpvd");
    /** Their creation and modification times become 0. */
    static final List<String> TIMED = Arrays.asList("mvhd", "tkhd", "mdhd");
    /**
     * The tracks that stay: a picture (vide; pict, the pictures of an image sequence such as an animated AVIF) and a
     * sound; every other track goes with its samples.
     */
    static final List<String> KEPT_HANDLERS = Arrays.asList("vide", "soun", "pict");
    static final String HEIF_HANDLER = "pict";
    static final List<String> HEIF_BLANKED_ITEMS = Arrays.asList("Exif", "mime", "uri ");
    static final byte[] EMPTY_EXIF_ITEM = {0, 0, 0, 0, 'M', 'M', 0, 0x2a, 0, 0, 0, 8, 0, 0, 0, 0, 0, 0};
    /** What a derived picture (a grid of tiles, an overlay, a tone map) is made of. */
    static final String HEIF_INPUTS = "dimg";
    /** An auxiliary picture of an item: its transparency, a depth map, a gain map, a matte. */
    static final String HEIF_AUXILIARY = "auxl";
    /** The auxiliary pictures that stay, by the type of their auxC: the transparency of the picture. */
    static final List<String> HEIF_ALPHA = Arrays.asList("urn:mpeg:mpegB:cicp:systems:auxiliary:alpha",
                                                         "urn:mpeg:hevc:2015:auxid:1");
    /** Properties of words a person wrote (a title, a description, tags): their text goes. */
    static final List<String> HEIF_DESCRIPTIONS = Collections.singletonList("udes");
    /** The flag of an infe that says its item is not to be shown. */
    static final int HEIF_HIDDEN = 1;
    /** The type a reference from a dropped item takes: no reader follows it. */
    static final String DROPPED_REFERENCE = "free";

    /** A box: its type, where it starts, its header (a uuid's 16 bytes counted), its basic header, where it ends. */
    private static final class Box
    {
        final String type;
        final long start;
        final long header;
        final long basic;
        final long end;

        Box(final String type, final long start, final long header, final long basic, final long end)
        {
            this.type = type;
            this.start = start;
            this.header = header;
            this.basic = basic;
            this.end = end;
        }

        long body()
        {
            return start + header;
        }
    }

    private static List<Box> boxes(final Source s, final long start, final long end) throws IOException, Unreadable
    {
        final List<Box> out = new ArrayList<>();
        long i = start;
        while (i < end)
        {
            if (i + 8 > end)
            {
                throw new Unreadable("cut in a box header");
            }
            long size = u32(s, i);
            final String type = new String(bytes(s, i + 4, 4), StandardCharsets.ISO_8859_1);
            long basic = 8;
            if (size == 1)
            {
                if (i + 16 > end)
                {
                    throw new Unreadable("cut in a large size");
                }
                size = u64(s, i + 8);
                basic = 16;
            }
            else if (size == 0)
            {
                size = end - i;
            }
            final long header = basic + ("uuid".equals(type) ? 16 : 0);
            if ((size < header) || (size > end - i))
            {
                throw new Unreadable("a box goes past its parent");
            }
            out.add(new Box(type, i, header, basic, i + size));
            i += size;
        }
        return out;
    }

    private static Box child(final Source s, final Box box, final String type) throws IOException, Unreadable
    {
        for (final Box found : boxes(s, box.body(), box.end))
        {
            if (found.type.equals(type))
            {
                return found;
            }
        }
        return null;
    }

    /** The changes of one cleaning in place, collected before any is made. */
    private static final class Changes
    {
        final List<Patch> patches = new ArrayList<>();
        /** The samples of the tracks that go, as [start, end) ranges. */
        final List<long[]> dropped = new ArrayList<>();

        /** A box becomes free space of the same length: its type "free", everything after its size zero. */
        void blank(final Box box)
        {
            patches.add(new Patch(box.start + 4, ascii("free"), 0L));
            patches.add(new Patch(box.start + box.basic, null, box.end - box.start - box.basic));
        }
    }

    private static void zeroTimes(final Source s, final Changes changes, final Box box)
            throws IOException, Unreadable
    {
        final long at = box.body();
        if (at >= box.end)
        {
            throw new Unreadable("a box too short for its times");
        }
        final long span = (s.u8(at) == 1) ? 16 : 8;
        if (at + 4 + span > box.end)
        {
            throw new Unreadable("a box too short for its times");
        }
        changes.patches.add(new Patch(at + 4, null, span));
    }

    /** The bytes of every sample a track's sample table names in the file, a run of a chunk at a time. */
    private static void sampleRanges(final Source s, final Box stbl, final List<long[]> into)
            throws IOException, Unreadable
    {
        Box sizesBox = child(s, stbl, "stsz");
        if (sizesBox == null)
        {
            sizesBox = child(s, stbl, "stz2");
        }
        if (sizesBox == null)
        {
            throw new Unreadable("a track to drop has no sample sizes");
        }
        final long at = sizesBox.body();
        final long count;
        final long fixed;
        final int bits;
        if ("stsz".equals(sizesBox.type))
        {
            need(sizesBox, at + 12);
            fixed = u32(s, at + 4);
            count = u32(s, at + 8);
            bits = (fixed != 0) ? 0 : 32;
        }
        else
        {
            need(sizesBox, at + 12);
            fixed = 0;
            bits = s.u8(at + 7);
            count = u32(s, at + 8);
            if ((bits != 16) && (bits != 8) && (bits != 4))
            {
                throw new Unreadable("stz2 field size");
            }
        }
        if (bits != 0)
        {
            need(sizesBox, at + 12 + (count * bits + 7) / 8);
        }
        if (count == 0)
        {
            return;
        }
        Box offsetsBox = child(s, stbl, "stco");
        if (offsetsBox == null)
        {
            offsetsBox = child(s, stbl, "co64");
        }
        final Box runsBox = child(s, stbl, "stsc");
        if ((offsetsBox == null) || (runsBox == null))
        {
            throw new Unreadable("a track to drop has no chunk offsets or no sample-to-chunk");
        }
        final long offsetsAt = offsetsBox.body();
        final boolean wide = "co64".equals(offsetsBox.type);
        need(offsetsBox, offsetsAt + 8);
        final long chunks = u32(s, offsetsAt + 4);
        need(offsetsBox, offsetsAt + 8 + chunks * (wide ? 8 : 4));
        final long runsAt = runsBox.body();
        need(runsBox, runsAt + 8);
        final long runCount = u32(s, runsAt + 4);
        need(runsBox, runsAt + 8 + 12 * runCount);
        final long[] firsts = new long[(int) runCount];
        final long[] perChunks = new long[(int) runCount];
        for (int k = 0; k < runCount; k++)
        {
            firsts[k] = u32(s, runsAt + 8 + 12L * k);
            perChunks[k] = u32(s, runsAt + 12 + 12L * k);
        }
        boolean sorted = true;
        for (int k = 1; k < runCount; k++)
        {
            sorted &= firsts[k - 1] <= firsts[k];
        }
        long sample = 0;
        int run = -1;
        for (long index = 1; index <= chunks; index++)
        {
            // The samples of this chunk: the last run, in the table's order, whose first chunk is not after it. In a
            // table sorted by first chunk (every writer's) that is found by walking on, else by reading them all.
            long perChunk = 0;
            if (sorted)
            {
                while ((run + 1 < runCount) && (firsts[run + 1] <= index))
                {
                    run++;
                }
                perChunk = (run >= 0) ? perChunks[run] : 0;
            }
            else
            {
                for (int k = 0; k < runCount; k++)
                {
                    if (firsts[k] <= index)
                    {
                        perChunk = perChunks[k];
                    }
                }
            }
            final long offset = wide ? u64(s, offsetsAt + 8 + 8 * (index - 1)) : u32(s, offsetsAt + 8 + 4 * (index - 1));
            long length = 0;
            for (long k = 0; (k < perChunk) && (sample < count); k++, sample++)
            {
                length += sampleSize(s, at, fixed, bits, sample);
            }
            if (perChunk > 0)
            {
                into.add(new long[]{offset, offset + length});
            }
            if (sample >= count)
            {
                break;
            }
        }
        if (sample != count)
        {
            throw new Unreadable("the sample table names fewer samples than it sizes");
        }
    }

    private static void need(final Box box, final long upTo) throws Unreadable
    {
        if (upTo > box.end)
        {
            throw new Unreadable("a box too short for its fields");
        }
    }

    private static long sampleSize(final Source s, final long at, final long fixed, final int bits, final long k)
            throws IOException
    {
        switch (bits)
        {
            case 0:
                return fixed;
            case 32:
                return u32(s, at + 12 + 4 * k);
            case 16:
                return u16(s, at + 12 + 2 * k);
            case 8:
                return s.u8(at + 12 + k);
            default:
                return (s.u8(at + 12 + k / 2) >> ((k % 2 == 0) ? 4 : 0)) & 15;
        }
    }

    /**
     * An ISO meta is a full box (version and flags before its children); a QuickTime one is not: its first child's type
     * stands where an ISO meta has the type of its hdlr.
     */
    private static boolean isFullMeta(final Source s, final Box box) throws IOException
    {
        final long at = box.body();
        return (at + 8 <= box.end) && !startsWith(s, at + 4, box.end, ascii("hdlr"));
    }

    /** The handler type of a track (its mdia's hdlr) or of a meta (its own hdlr). */
    private static String handlerOf(final Source s, final Box box) throws IOException, Unreadable
    {
        final Box holder = "trak".equals(box.type) ? child(s, box, "mdia") : box;
        if (holder == null)
        {
            return null;
        }
        final long start = holder.body() + (("meta".equals(holder.type) && isFullMeta(s, holder)) ? 4 : 0);
        for (final Box found : boxes(s, start, holder.end))
        {
            if ("hdlr".equals(found.type))
            {
                // As the reference slices it: four bytes, fewer at the end of the file.
                final long at = found.body() + 8;
                if (at >= s.length())
                {
                    return "";
                }
                return new String(bytes(s, at, (int) Math.min(4, s.length() - at)), StandardCharsets.ISO_8859_1);
            }
        }
        return null;
    }

    /**
     * Within the movie (or a fragment): metadata boxes blanked, times zeroed, a track of another kind than picture and
     * sound dropped (its box blanked, its samples kept to be zeroed).
     */
    private static void cleanMovieBox(final Source s, final Changes changes, final Box box)
            throws IOException, Unreadable
    {
        for (final Box found : boxes(s, box.body(), box.end))
        {
            if (BLANKED.contains(found.type))
            {
                changes.blank(found);
            }
            else if (TIMED.contains(found.type))
            {
                zeroTimes(s, changes, found);
            }
            else if ("trak".equals(found.type) && !KEPT_HANDLERS.contains(handlerOf(s, found)))
            {
                final Box mdia = child(s, found, "mdia");
                final Box minf = (mdia != null) ? child(s, mdia, "minf") : null;
                final Box stbl = (minf != null) ? child(s, minf, "stbl") : null;
                if (stbl != null)
                {
                    sampleRanges(s, stbl, changes.dropped);
                }
                changes.blank(found);
            }
            else if (MOVIE_CONTAINERS.contains(found.type))
            {
                cleanMovieBox(s, changes, found);
            }
        }
    }

    /** A cursor over the fields of an iloc. */
    private static final class Fields
    {
        private final Source s;
        private final long end;
        long at;

        Fields(final Source s, final long at, final long end)
        {
            this.s = s;
            this.at = at;
            this.end = end;
        }

        long take(final int size) throws IOException, Unreadable
        {
            if (at + size > end)
            {
                throw new Unreadable("iloc goes past its box");
            }
            long value = 0;
            for (int k = 0; k < size; k++)
            {
                value = (value << 8) | s.u8(at + k);
            }
            at += size;
            return value;
        }
    }

    /** Where an item of a HEIF lies: its construction method, its data reference, its base and its extents. */
    private static final class Place
    {
        final long method;
        final long reference;
        final long base;
        final List<long[]> extents = new ArrayList<>();

        Place(final long method, final long reference, final long base)
        {
            this.method = method;
            this.reference = reference;
            this.base = base;
        }
    }

    /** A reference between items (iref): its box, its type, the item it is from and the items it is to. */
    private static final class Reference
    {
        final Box box;
        final long from;
        final List<Long> to;

        Reference(final Box box, final long from, final List<Long> to)
        {
            this.box = box;
            this.from = from;
            this.to = to;
        }
    }

    /**
     * What cleanHeif reads in a picture's meta (section 3.5.1): the type and the infe of each item (iinf), its place
     * (iloc), the primary item (pitm), the references between items (iref), the properties (ipco) and which an item has
     * (ipma), the entity groups (grpl) and the item data box (idat).
     */
    private static final class HeifLayout
    {
        final Map<Long, String> types = new TreeMap<>();
        /** Where the body (version, flags) of each item's infe starts. */
        final Map<Long, Long> infes = new TreeMap<>();
        final Map<Long, Place> places = new TreeMap<>();
        Long primary;
        final List<Reference> references = new ArrayList<>();
        Box ipco;
        /** The boxes of ipco, in order: property index k is properties.get(k - 1); 0 is none. */
        List<Box> properties = new ArrayList<>();
        final Map<Long, List<Integer>> associations = new TreeMap<>();
        /** The entity groups (grpl) and the entities each names. */
        final List<Box> groups = new ArrayList<>();
        final List<List<Long>> groupEntities = new ArrayList<>();
        Box idat;
    }

    /** A big-endian unsigned field of {@code size} bytes (2 or 4). */
    private static long uint(final Source s, final long at, final int size) throws IOException
    {
        return (size == 2) ? u16(s, at) : u32(s, at);
    }

    /** The HeifLayout of a picture's meta (a full box); Unreadable when one of its boxes cannot be walked. */
    private static HeifLayout heifLayout(final Source s, final Box meta) throws IOException, Unreadable
    {
        final HeifLayout layout = new HeifLayout();
        for (final Box box : boxes(s, meta.body() + 4, meta.end))
        {
            final long at = box.body();
            if ("pitm".equals(box.type) || "iref".equals(box.type) || "iinf".equals(box.type))
            {
                // A full box: its version and flags.
                need(box, at + 4);
            }
            if ("pitm".equals(box.type) && (layout.primary == null))
            {
                final int size = (s.u8(at) == 0) ? 2 : 4;
                need(box, at + 4 + size);
                layout.primary = uint(s, at + 4, size);
            }
            else if ("idat".equals(box.type) && (layout.idat == null))
            {
                layout.idat = box;
            }
            else if ("iref".equals(box.type))
            {
                final int size = (s.u8(at) == 0) ? 2 : 4;
                for (final Box reference : boxes(s, at + 4, box.end))
                {
                    final long p = reference.body();
                    need(reference, p + size + 2);
                    final int count = u16(s, p + size);
                    need(reference, p + size + 2 + (long) count * size);
                    final List<Long> to = new ArrayList<>(count);
                    for (int k = 0; k < count; k++)
                    {
                        to.add(uint(s, p + size + 2 + (long) k * size, size));
                    }
                    layout.references.add(new Reference(reference, uint(s, p, size), to));
                }
            }
            else if ("iprp".equals(box.type))
            {
                for (final Box inner : boxes(s, at, box.end))
                {
                    final long body = inner.body();
                    if ("ipco".equals(inner.type) && (layout.ipco == null))
                    {
                        layout.ipco = inner;
                        layout.properties = boxes(s, body, inner.end);
                    }
                    else if ("ipma".equals(inner.type))
                    {
                        need(inner, body + 8);
                        final int size = (s.u8(body) < 1) ? 2 : 4;
                        final boolean wide = (s.u8(body + 3) & 1) != 0;
                        final long entries = u32(s, body + 4);
                        long p = body + 8;
                        for (long e = 0; e < entries; e++)
                        {
                            need(inner, p + size + 1);
                            final long item = uint(s, p, size);
                            final int count = s.u8(p + size);
                            p += size + 1;
                            need(inner, p + (long) count * (wide ? 2 : 1));
                            List<Integer> indices = layout.associations.get(item);
                            if (indices == null)
                            {
                                indices = new ArrayList<>();
                                layout.associations.put(item, indices);
                            }
                            for (int k = 0; k < count; k++)
                            {
                                indices.add(wide ? (u16(s, p) & 0x7FFF) : (s.u8(p) & 0x7F));
                                p += wide ? 2 : 1;
                            }
                        }
                    }
                }
            }
            else if ("grpl".equals(box.type))
            {
                for (final Box group : boxes(s, at, box.end))
                {
                    if ("free".equals(group.type) || "skip".equals(group.type))
                    {
                        continue;
                    }
                    final long p = group.body();
                    need(group, p + 12);
                    final long count = u32(s, p + 8);
                    need(group, p + 12 + 4 * count);
                    final List<Long> entities = new ArrayList<>();
                    for (long k = 0; k < count; k++)
                    {
                        entities.add(u32(s, p + 12 + 4 * k));
                    }
                    layout.groups.add(group);
                    layout.groupEntities.add(entities);
                }
            }
            else if ("iinf".equals(box.type))
            {
                final int version = s.u8(at);
                final long first = at + 4 + ((version == 0) ? 2 : 4);
                for (final Box infe : boxes(s, first, box.end))
                {
                    final long p = infe.body();
                    need(infe, p + 6);
                    final int v = s.u8(p);
                    final long item;
                    final String kind;
                    if (v >= 2)
                    {
                        item = (v == 2) ? u16(s, p + 4) : u32(s, p + 4);
                        final long typeAt = (v == 2) ? p + 8 : p + 10;
                        need(infe, typeAt + 4);
                        kind = new String(bytes(s, typeAt, 4), StandardCharsets.ISO_8859_1);
                    }
                    else
                    {
                        item = u16(s, p + 4);
                        kind = "mime";
                    }
                    layout.types.put(item, kind);
                    layout.infes.put(item, p);
                }
            }
            else if ("iloc".equals(box.type))
            {
                need(box, at + 6);
                final int version = s.u8(at);
                final int offsetSize = s.u8(at + 4) >> 4;
                final int lengthSize = s.u8(at + 4) & 15;
                final int baseSize = s.u8(at + 5) >> 4;
                final int indexSize = ((version == 1) || (version == 2)) ? (s.u8(at + 5) & 15) : 0;
                for (final int size : new int[]{offsetSize, lengthSize, baseSize, indexSize})
                {
                    if ((size != 0) && (size != 4) && (size != 8))
                    {
                        throw new Unreadable("iloc field size");
                    }
                }
                final Fields fields = new Fields(s, at + 6, box.end);
                final long count = fields.take((version < 2) ? 2 : 4);
                for (long k = 0; k < count; k++)
                {
                    final long item = fields.take((version < 2) ? 2 : 4);
                    final long method = ((version == 1) || (version == 2)) ? (fields.take(2) & 15) : 0;
                    final long reference = fields.take(2);
                    final Place place = new Place(method, reference, fields.take(baseSize));
                    final long extents = fields.take(2);
                    for (long e = 0; e < extents; e++)
                    {
                        fields.take(indexSize);
                        place.extents.add(new long[]{fields.take(offsetSize), fields.take(lengthSize)});
                    }
                    layout.places.put(item, place);
                }
            }
        }
        for (final List<Integer> indices : layout.associations.values())
        {
            for (final int index : indices)
            {
                if (index > layout.properties.size())
                {
                    throw new Unreadable("an association names a property past ipco");
                }
            }
        }
        return layout;
    }

    /** The type of the auxC property of an item (its URN up to its NUL), or null when it has none. */
    private static String heifTypeOfAuxiliary(final Source s, final HeifLayout layout, final long item)
            throws IOException
    {
        final List<Integer> indices = layout.associations.get(item);
        if (indices == null)
        {
            return null;
        }
        for (final int index : indices)
        {
            if (index == 0)
            {
                continue;
            }
            final Box property = layout.properties.get(index - 1);
            if ("auxC".equals(property.type))
            {
                final StringBuilder type = new StringBuilder();
                for (long k = property.body() + 4; k < property.end; k++)
                {
                    final int b = s.u8(k);
                    if (b == 0)
                    {
                        break;
                    }
                    type.append((char) b);
                }
                return type.toString();
            }
        }
        return null;
    }

    /**
     * The items of the picture shown (section 3.5.1): the primary item, every item an item of the set takes as an input
     * (dimg: the tiles of a grid, the inputs of an overlay or a tone map), and every auxiliary picture of an item of the
     * set (auxl) that is its transparency (HEIF_ALPHA), until the set grows no more.
     */
    private static Set<Long> heifKept(final Source s, final HeifLayout layout) throws IOException, Unreadable
    {
        final String primaryType = (layout.primary == null) ? null : layout.types.get(layout.primary);
        if ((primaryType == null) || HEIF_BLANKED_ITEMS.contains(primaryType))
        {
            throw new Unreadable("a picture without a primary item that is a picture");
        }
        final Set<Long> kept = new TreeSet<>();
        kept.add(layout.primary);
        boolean grown = true;
        while (grown)
        {
            grown = false;
            for (final Reference reference : layout.references)
            {
                final String type = reference.box.type;
                if (HEIF_INPUTS.equals(type) && kept.contains(reference.from))
                {
                    grown |= kept.addAll(reference.to);
                }
                else if (HEIF_AUXILIARY.equals(type) && !kept.contains(reference.from)
                         && !Collections.disjoint(kept, reference.to)
                         && HEIF_ALPHA.contains(heifTypeOfAuxiliary(s, layout, reference.from)))
                {
                    grown |= kept.add(reference.from);
                }
            }
        }
        return kept;
    }

    /**
     * The bytes of an item in the file, as [start, end) ranges; Unreadable when they are not all in it: in another file,
     * built from another item (construction method 2), or of an extent of no length (to the end) or past its place.
     */
    private static List<long[]> heifRanges(final Source s, final HeifLayout layout, final long item) throws Unreadable
    {
        final Place place = layout.places.get(item);
        final Box idat = layout.idat;
        if ((place.reference != 0) || ((place.method != 0) && (place.method != 1))
            || ((place.method == 1) && (idat == null)))
        {
            throw new Unreadable("an item is not in this file");
        }
        final long lo = (place.method == 0) ? 0 : idat.body();
        final long hi = (place.method == 0) ? s.length() : idat.end;
        final List<long[]> ranges = new ArrayList<>();
        for (final long[] extent : place.extents)
        {
            // Fields of 8 bytes are unsigned: one past a signed long, as one past the end, is past any place.
            if ((place.base < 0) || (place.base > hi) || (extent[0] < 0) || (extent[0] > hi) || (extent[1] <= 0)
                || (lo + place.base + extent[0] > hi - extent[1]))
            {
                throw new Unreadable("an item has an extent of no length or past its place");
            }
            final long begin = lo + place.base + extent[0];
            ranges.add(new long[]{begin, begin + extent[1]});
        }
        return ranges;
    }

    /**
     * The items of a picture's meta in the three sets of section 3.5.1: kept (the picture shown, heifKept), metadata
     * (Exif, XMP, any mime or uri item) and dropped (every other item: a thumbnail, an auxiliary picture other than the
     * transparency, a tone map, another picture).
     */
    static final class HeifParts
    {
        private final HeifLayout layout;
        final Set<Long> kept;
        final Set<Long> metadata = new TreeSet<>();
        final Set<Long> dropped = new TreeSet<>();

        private HeifParts(final HeifLayout layout, final Set<Long> kept)
        {
            this.layout = layout;
            for (final Map.Entry<Long, String> entry : layout.types.entrySet())
            {
                if (HEIF_BLANKED_ITEMS.contains(entry.getValue()))
                {
                    metadata.add(entry.getKey());
                }
            }
            this.kept = new TreeSet<>(kept);
            this.kept.removeAll(metadata);
            dropped.addAll(layout.types.keySet());
            dropped.removeAll(kept);
            dropped.removeAll(metadata);
        }

        /** The items whose infe in {@code data} (the bytes this was read from) says hidden. */
        List<Long> hidden(final byte[] data)
        {
            final List<Long> out = new ArrayList<>();
            for (final Map.Entry<Long, Long> entry : layout.infes.entrySet())
            {
                if ((data[(int) (entry.getValue() + 3)] & HEIF_HIDDEN) != 0)
                {
                    out.add(entry.getKey());
                }
            }
            return out;
        }

        /** The references, in their order, as "type from>to,to". */
        List<String> references()
        {
            final List<String> out = new ArrayList<>();
            for (final Reference reference : layout.references)
            {
                final StringBuilder line = new StringBuilder(reference.box.type).append(' ').append(reference.from)
                                                                                .append('>');
                for (int k = 0; k < reference.to.size(); k++)
                {
                    line.append((k == 0) ? "" : ",").append(reference.to.get(k));
                }
                out.add(line.toString());
            }
            return out;
        }
    }

    private static HeifParts heifParts(final Source s, final Box meta) throws IOException, Unreadable
    {
        final HeifLayout layout = heifLayout(s, meta);
        return new HeifParts(layout, heifKept(s, layout));
    }

    /** The parts of the picture of a HEIF or an AVIF, by its first top-level meta, as the cleaner reads them. */
    static HeifParts heifParts(final byte[] data) throws Unreadable
    {
        final Source s = of(data);
        try
        {
            for (final Box box : boxes(s, 0, s.length()))
            {
                if ("meta".equals(box.type))
                {
                    return heifParts(s, box);
                }
            }
            throw new Unreadable("no meta");
        }
        catch (IOException | RuntimeException e)
        {
            throw new Unreadable("walk");
        }
    }

    /** The byte at {@code at} as the patches made so far leave it, the last one that covers it counting. */
    private static int byteAfter(final Source s, final List<Patch> patches, final long at) throws IOException
    {
        int value = s.u8(at);
        for (final Patch patch : patches)
        {
            final long length = (patch.bytes != null) ? patch.bytes.length : patch.zeros;
            if ((patch.at <= at) && (at < patch.at + length))
            {
                value = (patch.bytes != null) ? (patch.bytes[(int) (at - patch.at)] & 0xFF) : 0;
            }
        }
        return value;
    }

    /**
     * A HEIF or AVIF picture cleaned in place (section 3.5.1), in this order:
     * <ol>
     * <li>the bytes of every metadata item and every dropped item (HeifParts) emptied where iloc places them: an Exif
     * item takes EMPTY_EXIF_ITEM and zeros, any other zeros; every item with a place must be in this file, and no byte
     * emptied may be a byte of a kept item;</li>
     * <li>every dropped item hidden (HEIF_HIDDEN in the flags of its infe);</li>
     * <li>every reference from a dropped item (iref) takes the type DROPPED_REFERENCE;</li>
     * <li>every entity group (grpl) that names a dropped item becomes free space;</li>
     * <li>the text of every description property (udes) becomes zeros: every byte after its version and flags.</li>
     * </ol>
     * The picture, its tiles, its transparency, its turn (irot, imir), its colour (colr) and every other property stay.
     */
    private static void cleanHeif(final Source s, final Changes changes, final Box meta)
            throws IOException, Unreadable
    {
        final HeifParts parts = heifParts(s, meta);
        final HeifLayout layout = parts.layout;
        final Map<Long, List<long[]>> places = new TreeMap<>();
        for (final Long item : layout.places.keySet())
        {
            places.put(item, heifRanges(s, layout, item));
        }
        final List<long[]> keptRanges = new ArrayList<>();
        for (final Long item : parts.kept)
        {
            final List<long[]> ranges = places.get(item);
            if (ranges != null)
            {
                keptRanges.addAll(ranges);
            }
        }
        final Set<Long> emptied = new TreeSet<>(parts.metadata);
        emptied.addAll(parts.dropped);
        for (final Long item : emptied)
        {
            final List<long[]> ranges = places.get(item);
            if (ranges == null)
            {
                throw new Unreadable("an item has no place");
            }
            long total = 0;
            for (final long[] range : ranges)
            {
                for (final long[] keptRange : keptRanges)
                {
                    if ((range[0] < keptRange[1]) && (keptRange[0] < range[1]))
                    {
                        throw new Unreadable("an item shares bytes with the picture");
                    }
                }
                total += range[1] - range[0];
            }
            final byte[] fill = ("Exif".equals(layout.types.get(item)) && (total >= EMPTY_EXIF_ITEM.length))
                                ? EMPTY_EXIF_ITEM : new byte[0];
            long k = 0;
            for (final long[] range : ranges)
            {
                final long length = range[1] - range[0];
                if (k < fill.length)
                {
                    final int head = (int) Math.min(length, fill.length - k);
                    changes.patches.add(new Patch(range[0], Arrays.copyOfRange(fill, (int) k, (int) k + head), 0L));
                    if (length > head)
                    {
                        changes.patches.add(new Patch(range[0] + head, null, length - head));
                    }
                }
                else
                {
                    changes.patches.add(new Patch(range[0], null, length));
                }
                k += length;
            }
        }
        for (final Long item : parts.dropped)
        {
            final long at = layout.infes.get(item) + 3;
            final int flags = byteAfter(s, changes.patches, at);
            changes.patches.add(new Patch(at, new byte[]{(byte) (flags | HEIF_HIDDEN)}, 0L));
        }
        for (final Reference reference : layout.references)
        {
            if (parts.dropped.contains(reference.from))
            {
                changes.patches.add(new Patch(reference.box.start + 4, ascii(DROPPED_REFERENCE), 0L));
            }
        }
        for (int g = 0; g < layout.groups.size(); g++)
        {
            if (!Collections.disjoint(parts.dropped, layout.groupEntities.get(g)))
            {
                changes.blank(layout.groups.get(g));
            }
        }
        for (final Box property : layout.properties)
        {
            if (HEIF_DESCRIPTIONS.contains(property.type))
            {
                final long body = property.body() + 4;
                if (property.end > body)
                {
                    changes.patches.add(new Patch(body, null, property.end - body));
                }
            }
        }
    }

    /**
     * An ISO base media file as it may go (section 3.5), as the patches that make it so: the same length, every offset
     * where it was. In the movie, each track and each fragment, udta, meta and uuid become free space; the times of
     * mvhd, tkhd and mdhd become 0; a track that is not a picture or a sound becomes free space and its samples zeros.
     * At the top, udta, uuid, prft and mpvd become free space, and a meta too unless it is a picture's (HEIF, AVIF),
     * which keeps only the picture it shows (cleanHeif). Unreadable before any patch when one cannot be made.
     */
    static List<Patch> bmffPatches(final Source s) throws IOException, Unreadable
    {
        final List<Box> top = boxes(s, 0, s.length());
        final Changes changes = new Changes();
        boolean fragmented = false;
        for (final Box box : top)
        {
            if ("moov".equals(box.type) || "moof".equals(box.type))
            {
                fragmented |= "moof".equals(box.type);
                cleanMovieBox(s, changes, box);
            }
            else if (BLANKED_TOP.contains(box.type))
            {
                changes.blank(box);
            }
            else if ("meta".equals(box.type))
            {
                if (HEIF_HANDLER.equals(handlerOf(s, box)) && isFullMeta(s, box))
                {
                    cleanHeif(s, changes, box);
                }
                else
                {
                    changes.blank(box);
                }
            }
        }
        if (!changes.dropped.isEmpty() && fragmented)
        {
            throw new Unreadable("a fragmented file with a track to drop");
        }
        for (final long[] range : changes.dropped)
        {
            boolean inside = false;
            for (final Box box : top)
            {
                if ("mdat".equals(box.type) && (box.body() <= range[0]) && (range[0] <= range[1])
                    && (range[1] <= box.end))
                {
                    inside = true;
                    break;
                }
            }
            if (!inside)
            {
                throw new Unreadable("a sample of a track to drop lies outside the media data");
            }
            changes.patches.add(new Patch(range[0], null, range[1] - range[0]));
        }
        return changes.patches;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // One entry for every kind (section 2)
    // ---------------------------------------------------------------------------------------------------------------

    /** What a file is by its first bytes, never by its name. */
    static Kind kindOf(final Source s) throws IOException
    {
        final long n = s.length();
        if ((n >= 3) && (s.u8(0) == 0xFF) && (s.u8(1) == 0xD8) && (s.u8(2) == 0xFF))
        {
            return Kind.JPEG;
        }
        if (startsWith(s, 0, n, PNG_SIGNATURE))
        {
            return Kind.PNG;
        }
        if (startsWith(s, 0, n, ascii("GIF87a")) || startsWith(s, 0, n, ascii("GIF89a")))
        {
            return Kind.GIF;
        }
        if (startsWith(s, 0, n, ascii("RIFF")) && startsWith(s, 8, n, ascii("WEBP")))
        {
            return Kind.WEBP;
        }
        if ((n >= 8) && BMFF_FIRST.contains(new String(bytes(s, 4, 4), StandardCharsets.ISO_8859_1)))
        {
            return Kind.BMFF;
        }
        return Kind.OTHER;
    }

    static Kind kindOf(final byte[] data)
    {
        try
        {
            return kindOf(of(data));
        }
        catch (IOException e)
        {
            return Kind.OTHER;
        }
    }

    /** The pieces a picture goes as; Unreadable for a video, for "other" and for a picture that cannot be walked. */
    static List<Piece> picturePieces(final Source s, final Kind kind) throws IOException, Unreadable
    {
        switch (kind)
        {
            case JPEG:
                return jpegPieces(s);
            case PNG:
                return pngPieces(s);
            case GIF:
                return gifPieces(s);
            case WEBP:
                return webpPieces(s);
            default:
                throw new Unreadable("no pieces for this kind");
        }
    }

    /** The file as it may go as media; Unreadable for a file this contract cannot clean (section 6). */
    static byte[] strip(final byte[] data) throws Unreadable
    {
        final Source s = of(data);
        try
        {
            final Kind kind = kindOf(s);
            if (kind == Kind.OTHER)
            {
                throw new Unreadable("no cleaning for other");
            }
            if (kind == Kind.BMFF)
            {
                final byte[] out = data.clone();
                for (final Patch patch : bmffPatches(s))
                {
                    if (patch.bytes != null)
                    {
                        System.arraycopy(patch.bytes, 0, out, (int) patch.at, patch.bytes.length);
                    }
                    else
                    {
                        Arrays.fill(out, (int) patch.at, (int) (patch.at + patch.zeros), (byte) 0);
                    }
                }
                return out;
            }
            final List<Piece> pieces = picturePieces(s, kind);
            long total = 0;
            for (final Piece piece : pieces)
            {
                total += piece.length();
            }
            final byte[] out = new byte[(int) total];
            int at = 0;
            for (final Piece piece : pieces)
            {
                if (piece.bytes != null)
                {
                    System.arraycopy(piece.bytes, 0, out, at, piece.bytes.length);
                }
                else
                {
                    System.arraycopy(data, (int) piece.from, out, at, (int) (piece.to - piece.from));
                }
                at += (int) piece.length();
            }
            return out;
        }
        catch (IOException e)
        {
            throw new Unreadable("read");
        }
        catch (RuntimeException e)
        {
            // A structure that names a place no array can hold, or a count past any size: not walked.
            throw new Unreadable("walk");
        }
    }

    /** Clean means cleaning changes nothing (section 5). */
    static boolean isClean(final byte[] data)
    {
        try
        {
            return Arrays.equals(strip(data), data);
        }
        catch (Unreadable e)
        {
            return false;
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // A file cleaned where it lies
    // ---------------------------------------------------------------------------------------------------------------

    /** What a cleaning of a file did. */
    enum Cleaned
    {
        /** It was clean: not one byte changed. */
        AS_IT_WAS,
        /** Its metadata went. */
        CHANGED
    }

    /**
     * Cleans {@code file} as media: a video in place, a picture written again into {@code scratch} (a file in the same
     * folder, removed after) and moved onto it. Unreadable, and the file as it was, when it cannot be cleaned so.
     */
    static Cleaned cleanFile(final File file, final File scratch) throws IOException, Unreadable
    {
        final Kind kind;
        List<Piece> pieces = null;
        List<Patch> patches = null;
        try (FileSource s = new FileSource(file))
        {
            kind = kindOf(s);
            if (kind == Kind.OTHER)
            {
                throw new Unreadable("no cleaning for other");
            }
            try
            {
                if (kind == Kind.BMFF)
                {
                    patches = bmffPatches(s);
                }
                else
                {
                    pieces = picturePieces(s, kind);
                    if (isWhole(s, pieces))
                    {
                        return Cleaned.AS_IT_WAS;
                    }
                    write(s, pieces, scratch);
                }
            }
            catch (RuntimeException e)
            {
                throw new Unreadable("walk");
            }
        }
        if (patches != null)
        {
            return patch(file, patches) ? Cleaned.CHANGED : Cleaned.AS_IT_WAS;
        }
        if (sameBytes(file, scratch))
        {
            //noinspection ResultOfMethodCallIgnored
            scratch.delete();
            return Cleaned.AS_IT_WAS;
        }
        java.nio.file.Files.move(scratch.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                                 java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        return Cleaned.CHANGED;
    }

    /** Whether the pieces are the source itself, byte for byte: a clean picture is not written again. */
    private static boolean isWhole(final Source s, final List<Piece> pieces) throws IOException
    {
        long at = 0;
        for (final Piece piece : pieces)
        {
            if (piece.bytes != null)
            {
                if (at + piece.bytes.length > s.length())
                {
                    return false;
                }
                for (int k = 0; k < piece.bytes.length; k++)
                {
                    if (s.u8(at + k) != (piece.bytes[k] & 0xFF))
                    {
                        return false;
                    }
                }
                at += piece.bytes.length;
            }
            else
            {
                if (piece.from != at)
                {
                    return false;
                }
                at = piece.to;
            }
        }
        return at == s.length();
    }

    /** Whether {@code length} bytes of {@code a} from {@code from} are those of {@code b} from {@code other}. */
    private static boolean same(final byte[] a, final int from, final byte[] b, final int other, final int length)
    {
        for (int k = 0; k < length; k++)
        {
            if (a[from + k] != b[other + k])
            {
                return false;
            }
        }
        return true;
    }

    /** Reads up to {@code length} bytes, fewer only at the end of the stream. */
    private static int readUpTo(final java.io.InputStream in, final byte[] into, final int length) throws IOException
    {
        int got = 0;
        while (got < length)
        {
            final int read = in.read(into, got, length - got);
            if (read < 0)
            {
                break;
            }
            got += read;
        }
        return got;
    }

    private static void write(final Source s, final List<Piece> pieces, final File into) throws IOException
    {
        boolean done = false;
        try (OutputStream out = new java.io.BufferedOutputStream(new FileOutputStream(into), 256 * 1024))
        {
            final byte[] buffer = new byte[256 * 1024];
            for (final Piece piece : pieces)
            {
                if (piece.bytes != null)
                {
                    out.write(piece.bytes);
                    continue;
                }
                long at = piece.from;
                while (at < piece.to)
                {
                    final int step = (int) Math.min(buffer.length, piece.to - at);
                    s.read(at, buffer, 0, step);
                    out.write(buffer, 0, step);
                    at += step;
                }
            }
            done = true;
        }
        finally
        {
            if (!done)
            {
                //noinspection ResultOfMethodCallIgnored
                into.delete();
            }
        }
    }

    private static boolean sameBytes(final File a, final File b) throws IOException
    {
        if (a.length() != b.length())
        {
            return false;
        }
        try (java.io.InputStream x = new java.io.BufferedInputStream(new java.io.FileInputStream(a));
             java.io.InputStream y = new java.io.BufferedInputStream(new java.io.FileInputStream(b)))
        {
            final byte[] p = new byte[64 * 1024];
            final byte[] q = new byte[64 * 1024];
            while (true)
            {
                final int read = readUpTo(x, p, p.length);
                final int other = readUpTo(y, q, q.length);
                if ((read != other) || !same(p, 0, q, 0, read))
                {
                    return false;
                }
                if (read < p.length)
                {
                    return true;
                }
            }
        }
    }

    /** Makes the patches in place; whether any byte changed. */
    private static boolean patch(final File file, final List<Patch> patches) throws IOException
    {
        boolean changed = false;
        final byte[] zeros = new byte[64 * 1024];
        final byte[] before = new byte[64 * 1024];
        try (RandomAccessFile out = new RandomAccessFile(file, "rw"))
        {
            for (final Patch p : patches)
            {
                long at = p.at;
                long left = (p.bytes != null) ? p.bytes.length : p.zeros;
                int from = 0;
                while (left > 0)
                {
                    final int step = (int) Math.min(zeros.length, left);
                    out.seek(at);
                    out.readFully(before, 0, step);
                    final boolean unchanged = (p.bytes != null) ? same(before, 0, p.bytes, from, step)
                                                                : same(before, 0, zeros, 0, step);
                    if (!unchanged)
                    {
                        changed = true;
                        out.seek(at);
                        if (p.bytes != null)
                        {
                            out.write(p.bytes, from, step);
                        }
                        else
                        {
                            out.write(zeros, 0, step);
                        }
                    }
                    at += step;
                    from += step;
                    left -= step;
                }
            }
            if (changed)
            {
                out.getFD().sync();
            }
        }
        return changed;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // The name of a media item (section 7)
    // ---------------------------------------------------------------------------------------------------------------

    /** What a file of kind bmff shows: a picture (HEIF, AVIF), a video (a track of pictures), or sound alone. */
    enum Holds
    {
        PICTURE, VIDEO, SOUND_OR_NOTHING
    }

    /**
     * A picture when a top-level meta, a full box, has the handler pict (a HEIF or an AVIF photo), else a video when a
     * track of its movie has the handler vide, else neither; Unreadable when its boxes cannot be walked.
     */
    static Holds holds(final Source s) throws IOException, Unreadable
    {
        try
        {
            final List<Box> top = boxes(s, 0, s.length());
            for (final Box box : top)
            {
                if ("meta".equals(box.type) && isFullMeta(s, box) && HEIF_HANDLER.equals(handlerOf(s, box)))
                {
                    return Holds.PICTURE;
                }
            }
            for (final Box box : top)
            {
                if ("moov".equals(box.type))
                {
                    for (final Box trak : boxes(s, box.body(), box.end))
                    {
                        if ("trak".equals(trak.type) && "vide".equals(handlerOf(s, trak)))
                        {
                            return Holds.VIDEO;
                        }
                    }
                }
            }
            return Holds.SOUND_OR_NOTHING;
        }
        catch (RuntimeException e)
        {
            throw new Unreadable("walk");
        }
    }

    /** The major brand of the first ftyp at the top of a file of kind bmff (four bytes, fewer at its end), or null. */
    static String majorBrand(final Source s) throws IOException, Unreadable
    {
        try
        {
            for (final Box box : boxes(s, 0, s.length()))
            {
                if ("ftyp".equals(box.type))
                {
                    final long at = box.body();
                    final int length = (int) Math.max(0, Math.min(4, s.length() - at));
                    return new String(bytes(s, at, length), StandardCharsets.ISO_8859_1);
                }
            }
            return null;
        }
        catch (RuntimeException e)
        {
            throw new Unreadable("walk");
        }
    }

    /**
     * The stem ("photo" or "video") and the extension of the name a media item goes with, read from its bytes as it
     * goes (vectors names); null for a file that is no photo or video by its bytes: sound alone, or a kind of section 6,
     * whose name the way it is sent decides.
     */
    static String[] mediaName(final Source s) throws IOException, Unreadable
    {
        final Kind kind = kindOf(s);
        switch (kind)
        {
            case JPEG:
                return new String[]{"photo", "jpg"};
            case PNG:
                return new String[]{"photo", "png"};
            case GIF:
                return new String[]{"photo", "gif"};
            case WEBP:
                return new String[]{"photo", "webp"};
            case BMFF:
                final Holds shown = holds(s);
                final String brand = majorBrand(s);
                if (shown == Holds.PICTURE)
                {
                    return new String[]{"photo", ("avif".equals(brand) || "avis".equals(brand)) ? "avif" : "heic"};
                }
                if (shown == Holds.VIDEO)
                {
                    if ((brand == null) || "qt  ".equals(brand))
                    {
                        return new String[]{"video", "mov"};
                    }
                    return new String[]{"video", brand.startsWith("3g") ? "3gp" : "mp4"};
                }
                return null;
            default:
                return null;
        }
    }

    static String[] mediaName(final byte[] data) throws Unreadable
    {
        try
        {
            return mediaName(of(data));
        }
        catch (IOException e)
        {
            throw new Unreadable("read");
        }
    }
}
