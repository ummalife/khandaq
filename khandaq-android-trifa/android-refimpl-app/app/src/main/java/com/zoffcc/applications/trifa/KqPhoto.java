package com.zoffcc.applications.trifa;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * KHANDAQ (task 16, stage 3, part 3, design/DESIGN.md "Your photo"): the arithmetic of a person's photo as the
 * reference tools/appearance/derive.py has it (oriented_size, photo_size, jpeg_attempts, blur_sigma, photo_samples,
 * jpeg_markers, jpeg_is_clean), checked against the vectors "backgrounds.photo" (KqPhotoTest), with what a client adds
 * to it: the Gaussian of the blur as three box passes with clamped edges, the picture scaled by area to fit the side of
 * the samples, the JPEG ladder over an encoder, the markers a written file may not carry taken out, and a new id from
 * the system's secure generator. No Android type here: the bitmaps are read and written by KqPhotoPictures.
 */
final class KqPhoto
{
    /** The markers of a JPEG file by their byte, as derive.JPEG_MARKERS names them. */
    private static final int SOI = 0xD8;
    private static final int EOI = 0xD9;
    private static final int SOS = 0xDA;
    private static final int APP0 = 0xE0;
    private static final int APP15 = 0xEF;
    private static final int COM = 0xFE;
    private static final byte[] JFIF = {'J', 'F', 'I', 'F', 0};
    /** The alpha of every pixel of a photo: opaque (a JPEG has no transparency). */
    static final int OPAQUE = 0xff << 24;
    /**
     * What a picture with transparency is laid on before it is kept (design/DESIGN.md "The picker"): white, the colour
     * of the contract, not of a theme.
     */
    static final int UNDER = OPAQUE | 0xffffff;

    private KqPhoto()
    {
    }

    /** A number rounded half up (derive._half_up). */
    static int halfUp(final double value)
    {
        return (int) Math.floor(value + 0.5);
    }

    /**
     * The size of a picture turned upright by its EXIF orientation (oriented_size): 5 to 8 turn it a quarter, so its
     * sides swap; 1 to 4 and any other value keep them. {width, height}.
     */
    @NonNull
    static int[] orientedSize(final int width, final int height, final int orientation)
    {
        return orientation >= 5 && orientation <= 8 ? new int[]{height, width} : new int[]{width, height};
    }

    /**
     * The size a chosen picture is kept at (photo_size): upright, then scaled so that its longer side is at most the
     * screen's longer side in pixels and never above PHOTO_LONGEST_SIDE; never enlarged; each side rounded half up, at
     * least 1. {width, height}.
     */
    @NonNull
    static int[] photoSize(final int width, final int height, final int orientation, final int screenLongest)
    {
        final int[] upright = orientedSize(width, height, orientation);
        final double top = Math.min(screenLongest, KqBackgroundTokens.PHOTO_LONGEST_SIDE);
        final double factor = Math.min(1.0, top / Math.max(upright[0], upright[1]));
        return new int[]{Math.max(1, halfUp(upright[0] * factor)), Math.max(1, halfUp(upright[1] * factor))};
    }

    /**
     * Whether a picture is refused before it is decoded (photo_too_large): only where the platform's decoder reads its
     * format whole ({@code decodesSmaller} false), and only above PHOTO_MOST_SOURCE_PIXELS (64 Mi pixels, 256 MiB
     * decoded); its size comes from the file's header. Android's decoders read every format at a smaller size.
     */
    static boolean photoTooLarge(final long width, final long height, final boolean decodesSmaller)
    {
        return !decodesSmaller && width * height > KqBackgroundTokens.PHOTO_MOST_SOURCE_PIXELS;
    }

    /** One encoding the ladder tries: a quality at a size. */
    static final class Attempt
    {
        final int quality;
        final int width;
        final int height;

        Attempt(final int quality, final int width, final int height)
        {
            this.quality = quality;
            this.width = width;
            this.height = height;
        }

        @Override
        public boolean equals(final Object other)
        {
            if (!(other instanceof Attempt))
            {
                return false;
            }
            final Attempt that = (Attempt) other;
            return quality == that.quality && width == that.width && height == that.height;
        }

        @Override
        public int hashCode()
        {
            return Arrays.hashCode(new int[]{quality, width, height});
        }

        @NonNull
        @Override
        public String toString()
        {
            return "q" + quality + " " + width + "x" + height;
        }
    }

    /**
     * The encodings Apply tries in order (jpeg_attempts): quality from PHOTO_QUALITY down by PHOTO_QUALITY_STEP to
     * PHOTO_LEAST_QUALITY at the kept size, then at the least quality each side times PHOTO_SHRINK (rounded half up)
     * while the longer side stays at least PHOTO_LEAST_SIDE; the last is written whatever its size.
     */
    @NonNull
    static List<Attempt> jpegAttempts(final int width, final int height)
    {
        final List<Attempt> out = new ArrayList<>();
        for (int q = KqBackgroundTokens.PHOTO_QUALITY; q >= KqBackgroundTokens.PHOTO_LEAST_QUALITY;
             q -= KqBackgroundTokens.PHOTO_QUALITY_STEP)
        {
            out.add(new Attempt(q, width, height));
        }
        int w = width;
        int h = height;
        while (true)
        {
            w = Math.max(1, halfUp(w * KqBackgroundTokens.PHOTO_SHRINK));
            h = Math.max(1, halfUp(h * KqBackgroundTokens.PHOTO_SHRINK));
            if (Math.max(w, h) < KqBackgroundTokens.PHOTO_LEAST_SIDE)
            {
                break;
            }
            out.add(new Attempt(KqBackgroundTokens.PHOTO_LEAST_QUALITY, w, h));
        }
        return out;
    }

    /** What makes a JPEG of the kept picture at an attempt's quality and size. */
    interface Encoder
    {
        @NonNull
        byte[] encode(@NonNull Attempt attempt) throws IOException;
    }

    /** The file the ladder wrote: its bytes and the attempt that made them, the attempts tried counted. */
    static final class Encoded
    {
        @NonNull
        final byte[] data;
        @NonNull
        final Attempt attempt;
        final int tried;

        Encoded(@NonNull final byte[] data, @NonNull final Attempt attempt, final int tried)
        {
            this.data = data;
            this.attempt = attempt;
            this.tried = tried;
        }
    }

    /**
     * The JPEG ladder: the attempts of {@link #jpegAttempts} in order, the first at most PHOTO_MOST_BYTES written, else
     * the last whatever its size.
     */
    @NonNull
    static Encoded ladder(final int width, final int height, @NonNull final Encoder encoder) throws IOException
    {
        final List<Attempt> attempts = jpegAttempts(width, height);
        byte[] data = null;
        Attempt used = null;
        int tried = 0;
        for (final Attempt attempt : attempts)
        {
            data = encoder.encode(attempt);
            used = attempt;
            tried++;
            if (data.length <= KqBackgroundTokens.PHOTO_MOST_BYTES)
            {
                break;
            }
        }
        if (data == null)
        {
            throw new IOException("no attempt");
        }
        return new Encoded(data, used, tried);
    }

    /**
     * The standard deviation in pixels of the Gaussian a blur setting means on a picture whose longer side is
     * {@code longest} (blur_sigma): blur thousandths of that side times PHOTO_BLUR_PER_MILLE.
     */
    static double blurSigma(final int blur, final int longest)
    {
        return blur * KqBackgroundTokens.PHOTO_BLUR_PER_MILLE * longest / 1000.0;
    }

    // ---- the blur: three box passes that approximate the Gaussian ----

    /**
     * The radii of three box passes whose sum of variances is closest to sigma squared (the widths are odd, the
     * smaller ones first); zero radii for a sigma under one box's step.
     */
    @NonNull
    static int[] boxRadii(final double sigma)
    {
        final int passes = 3;
        final double ideal = Math.sqrt(12 * sigma * sigma / passes + 1);
        int lower = (int) Math.floor(ideal);
        if (lower % 2 == 0)
        {
            lower--;
        }
        final int upper = lower + 2;
        final double idealCount = (12 * sigma * sigma - passes * lower * lower - 4.0 * passes * lower - 3.0 * passes)
                                  / (-4.0 * lower - 4);
        final long count = Math.round(idealCount);
        final int[] out = new int[passes];
        for (int i = 0; i < passes; i++)
        {
            out[i] = ((i < count ? lower : upper) - 1) / 2;
        }
        return out;
    }

    /** Whether a set of radii changes nothing (a blur of 0, or one smaller than a pixel's step). */
    static boolean still(@NonNull final int[] radii)
    {
        for (final int radius : radii)
        {
            if (radius > 0)
            {
                return false;
            }
        }
        return true;
    }

    /**
     * One line of opaque pixels (from {@code offset}, every {@code stride}, {@code length} of them) blurred in place by
     * the box passes: each pixel the mean of the 2r + 1 around it, the edges clamped (the border pixel stands for every
     * pixel beyond it), never faded to black. {@code scratch} holds at least {@code length} ints.
     */
    static void blurLine(@NonNull final int[] data, final int offset, final int stride, final int length,
                         @NonNull final int[] radii, @NonNull final int[] scratch)
    {
        for (final int radius : radii)
        {
            if (radius <= 0 || length <= 1)
            {
                continue;
            }
            for (int i = 0; i < length; i++)
            {
                scratch[i] = data[offset + i * stride];
            }
            final int width = 2 * radius + 1;
            int r = 0;
            int g = 0;
            int b = 0;
            for (int j = -radius; j <= radius; j++)
            {
                final int pixel = at(scratch, j, length);
                r += (pixel >> 16) & 0xff;
                g += (pixel >> 8) & 0xff;
                b += pixel & 0xff;
            }
            final int half = width / 2;
            for (int i = 0; i < length; i++)
            {
                data[offset + i * stride] = OPAQUE | (((r + half) / width) << 16) | (((g + half) / width) << 8)
                                            | ((b + half) / width);
                final int in = at(scratch, i + radius + 1, length);
                final int out = at(scratch, i - radius, length);
                r += ((in >> 16) & 0xff) - ((out >> 16) & 0xff);
                g += ((in >> 8) & 0xff) - ((out >> 8) & 0xff);
                b += (in & 0xff) - (out & 0xff);
            }
        }
    }

    /** A pixel of a line, the edges clamped: before the first, the first; after the last, the last. */
    private static int at(@NonNull final int[] line, final int index, final int length)
    {
        return line[index < 0 ? 0 : (index >= length ? length - 1 : index)];
    }

    /** A whole picture of opaque pixels, row by row, blurred in place by the Gaussian of sigma (tests, small pictures). */
    static void blur(@NonNull final int[] pixels, final int width, final int height, final double sigma)
    {
        final int[] radii = boxRadii(sigma);
        if (still(radii))
        {
            return;
        }
        final int[] scratch = new int[Math.max(width, height)];
        for (int y = 0; y < height; y++)
        {
            blurLine(pixels, y * width, 1, width, radii, scratch);
        }
        for (int x = 0; x < width; x++)
        {
            blurLine(pixels, x, width, height, radii, scratch);
        }
    }

    // ---- the samples ----

    /** Where the rows of a picture come from: row y into {@code into}, {@code width} opaque pixels. */
    interface Rows
    {
        void row(int y, @NonNull int[] into);
    }

    /** The size a picture is scaled to by area to fit a side: never enlarged, each side rounded half up, at least 1. */
    @NonNull
    static int[] fitSide(final int width, final int height, final int side)
    {
        final double factor = Math.min(1.0, (double) side / Math.max(width, height));
        return new int[]{Math.max(1, halfUp(width * factor)), Math.max(1, halfUp(height * factor))};
    }

    /**
     * A picture scaled by area to fit PHOTO_SAMPLE_SIDE (design/DESIGN.md "Dim and the samples"): each pixel of the
     * small picture the mean of the pixels it covers, each weighted by the share of it covered. Read row by row, so
     * nothing but the small picture is held. Returns the small picture's pixels, row by row; {@code size} gets its
     * width and height.
     */
    @NonNull
    static int[] scaleByArea(@NonNull final Rows rows, final int width, final int height, @NonNull final int[] size)
    {
        final int[] small = fitSide(width, height, KqBackgroundTokens.PHOTO_SAMPLE_SIDE);
        final int tw = small[0];
        final int th = small[1];
        size[0] = tw;
        size[1] = th;
        final double fx = (double) tw / width;
        final double fy = (double) th / height;
        final double[] sums = new double[tw * th * 3];
        final double[] weights = new double[tw * th];
        final double[] line = new double[tw * 3];
        final double[] lineWeights = new double[tw];
        final int[] row = new int[width];
        for (int y = 0; y < height; y++)
        {
            rows.row(y, row);
            Arrays.fill(line, 0);
            Arrays.fill(lineWeights, 0);
            for (int x = 0; x < width; x++)
            {
                final double start = x * fx;
                final double end = (x + 1) * fx;
                final int pixel = row[x];
                for (int tx = (int) Math.floor(start); tx < tw && tx < end; tx++)
                {
                    final double share = Math.min(end, tx + 1) - Math.max(start, tx);
                    if (share <= 0)
                    {
                        continue;
                    }
                    line[tx * 3] += share * ((pixel >> 16) & 0xff);
                    line[tx * 3 + 1] += share * ((pixel >> 8) & 0xff);
                    line[tx * 3 + 2] += share * (pixel & 0xff);
                    lineWeights[tx] += share;
                }
            }
            final double start = y * fy;
            final double end = (y + 1) * fy;
            for (int ty = (int) Math.floor(start); ty < th && ty < end; ty++)
            {
                final double share = Math.min(end, ty + 1) - Math.max(start, ty);
                if (share <= 0)
                {
                    continue;
                }
                for (int tx = 0; tx < tw; tx++)
                {
                    final int at = ty * tw + tx;
                    sums[at * 3] += share * line[tx * 3];
                    sums[at * 3 + 1] += share * line[tx * 3 + 1];
                    sums[at * 3 + 2] += share * line[tx * 3 + 2];
                    weights[at] += share * lineWeights[tx];
                }
            }
        }
        final int[] out = new int[tw * th];
        for (int i = 0; i < out.length; i++)
        {
            final double weight = weights[i] > 0 ? weights[i] : 1;
            out[i] = OPAQUE | (channel(sums[i * 3] / weight) << 16) | (channel(sums[i * 3 + 1] / weight) << 8)
                     | channel(sums[i * 3 + 2] / weight);
        }
        return out;
    }

    private static int channel(final double value)
    {
        return (int) Math.max(0, Math.min(255, Math.rint(value)));
    }

    /**
     * A photo's two samples (photo_samples): of its pixels (the picture as it will be stored, scaled by area to fit
     * PHOTO_SAMPLE_SIDE), sorted by OKLab lightness (a tie keeps the order of the pixels), the darkest and the lightest
     * share (PHOTO_SAMPLES: 5 % each, rounded half up, at least one pixel), each the mean of its OKLab coordinates.
     * {darkest, lightest}, opaque.
     */
    @NonNull
    static int[] photoSamples(@NonNull final int[] pixels)
    {
        final int count = pixels.length;
        if (count == 0)
        {
            throw new IllegalArgumentException("no pixel");
        }
        final double[][] labs = new double[count][];
        final Integer[] order = new Integer[count];
        for (int i = 0; i < count; i++)
        {
            labs[i] = KqDerive.oklab(pixels[i]);
            order[i] = i;
        }
        // A stable sort by lightness: a tie keeps the order of the pixels.
        Arrays.sort(order, Comparator.comparingDouble(i -> labs[i][0]));
        final int dark = Math.max(1, halfUp(count * KqBackgroundTokens.PHOTO_SAMPLES[0]));
        final int light = Math.max(1, halfUp(count * (1 - KqBackgroundTokens.PHOTO_SAMPLES[1])));
        return new int[]{mean(labs, order, 0, dark), mean(labs, order, count - light, count)};
    }

    @ColorInt
    private static int mean(@NonNull final double[][] labs, @NonNull final Integer[] order, final int from,
                            final int to)
    {
        double l = 0;
        double a = 0;
        double b = 0;
        for (int i = from; i < to; i++)
        {
            final double[] lab = labs[order[i]];
            l += lab[0];
            a += lab[1];
            b += lab[2];
        }
        final int n = to - from;
        l /= n;
        a /= n;
        b /= n;
        return KqDerive.fromOklch(l, Math.hypot(a, b), KqDerive.floorMod(Math.toDegrees(Math.atan2(b, a)), 360));
    }

    /** The samples as the entry keeps them: two #rrggbb in lower case. */
    @NonNull
    static String[] sampleWords(@NonNull final int[] samples)
    {
        final String[] out = new String[samples.length];
        for (int i = 0; i < samples.length; i++)
        {
            out[i] = KqDerive.hex(samples[i] | OPAQUE);
        }
        return out;
    }

    // ---- the JPEG file ----

    /**
     * The markers of a JPEG file in order, as names (jpeg_markers): SOI, APP0 to APP15, DQT, SOF0, DHT, SOS, EOI, COM,
     * ...; the entropy coded data after SOS is passed over, restart markers too; APP0 that is not JFIF is
     * "APP0-NOT-JFIF", a file that does not start with SOI "NOT-JPEG".
     */
    @NonNull
    static List<String> jpegMarkers(@NonNull final byte[] data)
    {
        final List<String> out = new ArrayList<>();
        walk(data, (marker, name, start, end) -> {
            out.add(name);
            return true;
        });
        return out;
    }

    /** Whether a written photo carries nothing but its pixels (jpeg_is_clean): every marker among PHOTO_MARKERS. */
    static boolean jpegIsClean(@NonNull final byte[] data)
    {
        final List<String> allowed = Arrays.asList(KqBackgroundTokens.PHOTO_MARKERS);
        for (final String name : jpegMarkers(data))
        {
            if (!allowed.contains(name))
            {
                return false;
            }
        }
        return true;
    }

    /**
     * The file with nothing but its pixels: every APPn but a JFIF APP0 (EXIF, XMP, an ICC profile, IPTC, ...) and every
     * comment taken out, and nothing after EOI. An encoder may add an ICC profile of its own (Skia writes one for an
     * sRGB bitmap); the pixels are sRGB, so it says nothing. Throws when what is left is still not clean.
     */
    @NonNull
    static byte[] clean(@NonNull final byte[] data) throws IOException
    {
        if (data.length < 4 || (data[0] & 0xff) != 0xFF || (data[1] & 0xff) != SOI)
        {
            throw new IOException("not a jpeg");
        }
        final ByteArrayOutputStream out = new ByteArrayOutputStream(data.length);
        final int[] copied = {0};
        final int[] last = {data.length};
        walk(data, (marker, name, start, end) -> {
            final boolean drop = marker == COM || (marker >= APP0 && marker <= APP15 && !"APP0".equals(name));
            if (drop)
            {
                out.write(data, copied[0], start - copied[0]);
                copied[0] = end;
            }
            if (marker == EOI)
            {
                last[0] = end;
            }
            return true;
        });
        if (last[0] > copied[0])
        {
            out.write(data, copied[0], last[0] - copied[0]);
        }
        final byte[] made = out.toByteArray();
        if (!jpegIsClean(made))
        {
            throw new IOException("markers left");
        }
        return made;
    }

    /** A marker the walk met: its byte, its name, where it starts and where its segment (with SOS its data) ends. */
    private interface Visit
    {
        boolean marker(int marker, @NonNull String name, int start, int end);
    }

    /** The walk of derive.jpeg_markers over a file: each marker in order with its segment. */
    private static void walk(@NonNull final byte[] data, @NonNull final Visit visit)
    {
        final int size = data.length;
        if (size < 2 || (data[0] & 0xff) != 0xFF || (data[1] & 0xff) != SOI)
        {
            visit.marker(-1, "NOT-JPEG", 0, 0);
            return;
        }
        int i = 0;
        while (i < size - 1)
        {
            if ((data[i] & 0xff) != 0xFF)
            {
                i++;
                continue;
            }
            final int marker = data[i + 1] & 0xff;
            if (marker == 0x00 || marker == 0xFF || (marker >= 0xD0 && marker <= 0xD7))
            {
                i += marker == 0xFF ? 1 : 2;
                continue;
            }
            String name = nameOf(marker);
            if (marker == SOI || marker == EOI)
            {
                visit.marker(marker, name, i, i + 2);
                i += 2;
                if (marker == EOI)
                {
                    break;
                }
                continue;
            }
            final int length = i + 3 < size ? ((data[i + 2] & 0xff) << 8) | (data[i + 3] & 0xff)
                                            : (i + 2 < size ? data[i + 2] & 0xff : 0);
            if (marker == SOS)
            {
                final int start = i;
                i += 2 + length;
                while (i < size - 1 && !((data[i] & 0xff) == 0xFF && (data[i + 1] & 0xff) != 0x00
                                         && !((data[i + 1] & 0xff) >= 0xD0 && (data[i + 1] & 0xff) <= 0xD7)))
                {
                    i++;
                }
                visit.marker(marker, name, start, Math.min(i, size));
                continue;
            }
            if (marker == APP0 && !jfif(data, i + 4))
            {
                name = "APP0-NOT-JFIF";
            }
            visit.marker(marker, name, i, Math.min(i + 2 + length, size));
            i += 2 + length;
        }
    }

    private static boolean jfif(@NonNull final byte[] data, final int at)
    {
        if (at + JFIF.length > data.length)
        {
            return false;
        }
        for (int k = 0; k < JFIF.length; k++)
        {
            if (data[at + k] != JFIF[k])
            {
                return false;
            }
        }
        return true;
    }

    @NonNull
    private static String nameOf(final int marker)
    {
        switch (marker)
        {
            case SOI:
                return "SOI";
            case EOI:
                return "EOI";
            case SOS:
                return "SOS";
            case 0xDB:
                return "DQT";
            case 0xC4:
                return "DHT";
            case 0xDD:
                return "DRI";
            case COM:
                return "COM";
            case 0xC0:
                return "SOF0";
            case 0xC1:
                return "SOF1";
            case 0xC2:
                return "SOF2";
            default:
                if (marker >= APP0 && marker <= APP15)
                {
                    return "APP" + (marker - APP0);
                }
                return String.format(Locale.ROOT, "0x%02X", marker);
        }
    }

    // ---- the id ----

    /** A new photo's id: 64 random bits of the system's secure generator as 16 lower case hex digits. */
    @NonNull
    static String newId(@NonNull final SecureRandom random)
    {
        final byte[] bytes = new byte[8];
        random.nextBytes(bytes);
        final StringBuilder out = new StringBuilder(16);
        for (final byte value : bytes)
        {
            out.append(String.format(Locale.ROOT, "%02x", value & 0xff));
        }
        return out.toString();
    }
}
