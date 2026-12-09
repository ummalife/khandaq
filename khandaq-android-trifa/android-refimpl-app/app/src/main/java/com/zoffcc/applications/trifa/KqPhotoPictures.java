package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.ContentResolver;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorSpace;
import android.graphics.ImageDecoder;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Build;
import android.util.DisplayMetrics;
import android.util.Size;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;

/**
 * KHANDAQ (task 16, stage 3, part 3, design/DESIGN.md "Your photo"): a person's photo as bitmaps. The picture the
 * picker gave is decoded at about the size it is kept at, never whole at a camera's full size: ImageDecoder with a
 * target size on API 28 and up (it turns the picture upright by its orientation itself), BitmapFactory with
 * inSampleSize and android.media.ExifInterface (its stream constructor) on 26 and 27; upright, at the kept size
 * (KqPhoto.photoSize), sRGB, laid on white when it has transparency, its first frame when it moves. Then the blur
 * (three box passes with clamped edges, a line at a time), the samples (scaled by area to fit 64), and the JPEG
 * (Bitmap.compress through the ladder, with nothing but its pixels left). Every step runs off the main thread; a failure
 * is an IOException that names the step only, never the picture, its address or its pixels.
 */
final class KqPhotoPictures
{
    /** The columns blurred at a time: a strip of them, read and written whole. */
    private static final int STRIP = 32;
    /**
     * Whether the decoders here read a picture at a smaller size: ImageDecoder with a target size and BitmapFactory with
     * inSampleSize read every format so, so no picture is refused by its size (KqPhoto.photoTooLarge).
     */
    static final boolean DECODES_SMALLER = true;

    private KqPhotoPictures()
    {
    }

    /** The screen's longer side in pixels, from the window's metrics (the size a photo is kept at, at most). */
    static int screenLongest(@NonNull final Activity activity)
    {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
        {
            final Rect bounds = activity.getWindowManager().getMaximumWindowMetrics().getBounds();
            return Math.max(bounds.width(), bounds.height());
        }
        final DisplayMetrics metrics = new DisplayMetrics();
        //noinspection deprecation
        activity.getWindowManager().getDefaultDisplay().getRealMetrics(metrics);
        return Math.max(metrics.widthPixels, metrics.heightPixels);
    }

    // ---- decoding ----

    /** What opens a picture's bytes again (a picker's address through the ContentResolver, a file in the tests). */
    interface Source
    {
        @NonNull
        InputStream open() throws IOException;
    }

    /** A picture the picker gave, through the ContentResolver. */
    @NonNull
    static Source of(@NonNull final ContentResolver resolver, @NonNull final Uri uri)
    {
        return () -> {
            final InputStream in = resolver.openInputStream(uri);
            if (in == null)
            {
                throw new IOException("open");
            }
            return in;
        };
    }

    /**
     * A chosen picture decoded upright at the kept size for a screen whose longer side is {@code screenLongest},
     * opaque and sRGB. Throws when it does not decode, or decodes to nothing.
     */
    @NonNull
    static Bitmap decode(@NonNull final ContentResolver resolver, @NonNull final Uri uri, final int screenLongest)
            throws IOException
    {
        try
        {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
            {
                return opaque(decodeTargeted(ImageDecoder.createSource(resolver, uri), screenLongest));
            }
            return decodeSampled(of(resolver, uri), screenLongest);
        }
        catch (IOException | RuntimeException | OutOfMemoryError e)
        {
            // The step only: what the platform says may name the picture.
            throw new IOException("decode");
        }
    }

    /**
     * KHANDAQ (task 16, stage 5): the picture of an imported appearance, a JPEG checked by KqExchange, decoded as a
     * chosen one is: upright at the kept size for a screen whose longer side is {@code screenLongest}, opaque, sRGB.
     * Throws when it does not decode, or decodes to nothing ("photo").
     */
    @NonNull
    static Bitmap decode(@NonNull final byte[] jpeg, final int screenLongest) throws IOException
    {
        try
        {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
            {
                return opaque(decodeTargeted(ImageDecoder.createSource(java.nio.ByteBuffer.wrap(jpeg)),
                                             screenLongest));
            }
            return decodeSampled(() -> new java.io.ByteArrayInputStream(jpeg), screenLongest);
        }
        catch (IOException | RuntimeException | OutOfMemoryError e)
        {
            // The step only.
            throw new IOException("decode");
        }
    }

    /** API 28 and up: ImageDecoder at the kept size, upright by the picture's orientation, in software, sRGB. */
    @RequiresApi(api = Build.VERSION_CODES.P)
    @NonNull
    static Bitmap decodeTargeted(@NonNull final ImageDecoder.Source source, final int screenLongest)
            throws IOException
    {
        final Bitmap bitmap = ImageDecoder.decodeBitmap(source, (decoder, info, src) -> {
            // The size ImageDecoder reports is the upright one: it applies the orientation itself.
            final Size size = info.getSize();
            if (KqPhoto.photoTooLarge(size.getWidth(), size.getHeight(), DECODES_SMALLER))
            {
                throw new IllegalArgumentException("size");
            }
            final int[] kept = KqPhoto.photoSize(size.getWidth(), size.getHeight(), ExifInterface.ORIENTATION_NORMAL,
                                                 screenLongest);
            decoder.setTargetSize(kept[0], kept[1]);
            decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB));
        });
        if (bitmap == null || bitmap.getWidth() <= 0 || bitmap.getHeight() <= 0)
        {
            throw new IOException("decode");
        }
        return bitmap;
    }

    /**
     * API 26 and 27: BitmapFactory sampled down by a power of two to no less than the kept size, the orientation read
     * by ExifInterface from the stream, then turned and scaled onto white at the kept size.
     */
    @NonNull
    static Bitmap decodeSampled(@NonNull final Source source, final int screenLongest) throws IOException
    {
        final BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream in = source.open())
        {
            BitmapFactory.decodeStream(in, null, bounds);
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0
            || KqPhoto.photoTooLarge(bounds.outWidth, bounds.outHeight, DECODES_SMALLER))
        {
            throw new IOException("decode");
        }
        int orientation = ExifInterface.ORIENTATION_NORMAL;
        try (InputStream in = source.open())
        {
            orientation = new ExifInterface(in).getAttributeInt(ExifInterface.TAG_ORIENTATION,
                                                                ExifInterface.ORIENTATION_NORMAL);
        }
        catch (IOException | RuntimeException e)
        {
            // No orientation to read: the picture stands as it is stored.
        }
        final int[] kept = KqPhoto.photoSize(bounds.outWidth, bounds.outHeight, orientation, screenLongest);
        // The kept size before the turn: what the stored picture is sampled down towards.
        final int[] raw = KqPhoto.orientedSize(kept[0], kept[1], orientation);
        int sample = 1;
        while (bounds.outWidth / (sample * 2) >= raw[0] && bounds.outHeight / (sample * 2) >= raw[1])
        {
            sample *= 2;
        }
        final BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample;
        options.inPreferredConfig = Bitmap.Config.ARGB_8888;
        options.inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB);
        final Bitmap decoded;
        try (InputStream in = source.open())
        {
            decoded = BitmapFactory.decodeStream(in, null, options);
        }
        if (decoded == null || decoded.getWidth() <= 0 || decoded.getHeight() <= 0)
        {
            throw new IOException("decode");
        }
        final Bitmap out = Bitmap.createBitmap(kept[0], kept[1], Bitmap.Config.ARGB_8888);
        out.eraseColor(KqPhoto.UNDER);
        final Matrix turn = orientation(orientation, decoded.getWidth(), decoded.getHeight());
        final int[] upright = KqPhoto.orientedSize(decoded.getWidth(), decoded.getHeight(), orientation);
        turn.postScale((float) kept[0] / upright[0], (float) kept[1] / upright[1]);
        new Canvas(out).drawBitmap(decoded, turn, new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG));
        decoded.recycle();
        return out;
    }

    /**
     * The matrix that turns a picture of {@code width} by {@code height} upright by its EXIF orientation (1 to 8; any
     * other value stands as 1), its top left corner kept at the origin.
     */
    @NonNull
    static Matrix orientation(final int orientation, final int width, final int height)
    {
        final Matrix matrix = new Matrix();
        switch (orientation)
        {
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL:
                matrix.postScale(-1, 1);
                matrix.postTranslate(width, 0);
                break;
            case ExifInterface.ORIENTATION_ROTATE_180:
                matrix.postRotate(180);
                matrix.postTranslate(width, height);
                break;
            case ExifInterface.ORIENTATION_FLIP_VERTICAL:
                matrix.postScale(1, -1);
                matrix.postTranslate(0, height);
                break;
            case ExifInterface.ORIENTATION_TRANSPOSE:
                matrix.postRotate(90);
                matrix.postScale(-1, 1);
                break;
            case ExifInterface.ORIENTATION_ROTATE_90:
                matrix.postRotate(90);
                matrix.postTranslate(height, 0);
                break;
            case ExifInterface.ORIENTATION_TRANSVERSE:
                matrix.postRotate(-90);
                matrix.postScale(-1, 1);
                matrix.postTranslate(height, width);
                break;
            case ExifInterface.ORIENTATION_ROTATE_270:
                matrix.postRotate(-90);
                matrix.postTranslate(0, width);
                break;
            default:
                break;
        }
        return matrix;
    }

    /**
     * A decoded picture opaque in ARGB_8888: one with transparency laid on white (a JPEG has none), another
     * configuration copied; the picture itself when it is both already.
     */
    @NonNull
    static Bitmap opaque(@NonNull final Bitmap bitmap)
    {
        if (!bitmap.hasAlpha() && bitmap.getConfig() == Bitmap.Config.ARGB_8888)
        {
            return bitmap;
        }
        final Bitmap out = Bitmap.createBitmap(bitmap.getWidth(), bitmap.getHeight(), Bitmap.Config.ARGB_8888);
        out.eraseColor(KqPhoto.UNDER);
        new Canvas(out).drawBitmap(bitmap, 0, 0, new Paint(Paint.FILTER_BITMAP_FLAG));
        bitmap.recycle();
        out.setHasAlpha(false);
        return out;
    }

    /**
     * A stored photo of the profile decoded for a conversation or the screen: the file as it was written (upright,
     * blurred, at most the screen's size), sampled down only when it is much larger than the screen. Null when it
     * does not decode.
     */
    @Nullable
    static Bitmap decodeStored(@NonNull final File file, final int screenLongest)
    {
        try
        {
            final BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(file.getPath(), bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0)
            {
                return null;
            }
            int sample = 1;
            while (Math.max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= Math.max(1, screenLongest))
            {
                sample *= 2;
            }
            final BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sample;
            options.inPreferredConfig = Bitmap.Config.ARGB_8888;
            options.inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB);
            return BitmapFactory.decodeFile(file.getPath(), options);
        }
        catch (RuntimeException | OutOfMemoryError e)
        {
            return null;
        }
    }

    // ---- the blur, the samples, the JPEG ----

    /**
     * {@code source} blurred into {@code into} (the same size, ARGB_8888, mutable) by the Gaussian of a blur setting
     * (KqPhoto.blurSigma of the picture's longer side): the rows, then the columns a strip at a time, so nothing but a
     * line or a strip is held beside the two bitmaps. A blur of 0 copies the pixels.
     */
    static void blurInto(@NonNull final Bitmap source, @NonNull final Bitmap into, final int blur)
    {
        final int width = source.getWidth();
        final int height = source.getHeight();
        final int[] radii = KqPhoto.boxRadii(KqPhoto.blurSigma(blur, Math.max(width, height)));
        final int[] row = new int[width];
        final int[] scratch = new int[Math.max(width, height)];
        for (int y = 0; y < height; y++)
        {
            source.getPixels(row, 0, width, 0, y, width, 1);
            KqPhoto.blurLine(row, 0, 1, width, radii, scratch);
            into.setPixels(row, 0, width, 0, y, width, 1);
        }
        if (KqPhoto.still(radii))
        {
            return;
        }
        final int[] strip = new int[STRIP * height];
        for (int x = 0; x < width; x += STRIP)
        {
            final int columns = Math.min(STRIP, width - x);
            into.getPixels(strip, 0, columns, x, 0, columns, height);
            for (int c = 0; c < columns; c++)
            {
                KqPhoto.blurLine(strip, c, columns, height, radii, scratch);
            }
            into.setPixels(strip, 0, columns, x, 0, columns, height);
        }
    }

    /** A photo's two samples from the picture as it will be stored, scaled by area to fit 64 (KqPhoto). */
    @NonNull
    static int[] samples(@NonNull final Bitmap picture)
    {
        final int width = picture.getWidth();
        final int[] size = new int[2];
        final int[] small = KqPhoto.scaleByArea((y, into) -> picture.getPixels(into, 0, width, 0, y, width, 1), width,
                                                picture.getHeight(), size);
        return KqPhoto.photoSamples(small);
    }

    /**
     * The file of a photo: the JPEG ladder over the picture (quality 85 to 60, then smaller), the first at most
     * 1.5 MB, with nothing but its pixels (KqPhoto.clean); the last attempt whatever its size.
     */
    @NonNull
    static KqPhoto.Encoded encode(@NonNull final Bitmap picture) throws IOException
    {
        return KqPhoto.ladder(picture.getWidth(), picture.getHeight(), attempt -> {
            final Bitmap scaled = attempt.width == picture.getWidth() && attempt.height == picture.getHeight()
                                  ? picture : Bitmap.createScaledBitmap(picture, attempt.width, attempt.height, true);
            try
            {
                final ByteArrayOutputStream out = new ByteArrayOutputStream(KqBackgroundTokens.PHOTO_MOST_BYTES);
                if (!scaled.compress(Bitmap.CompressFormat.JPEG, attempt.quality, out))
                {
                    throw new IOException("encode");
                }
                return KqPhoto.clean(out.toByteArray());
            }
            finally
            {
                if (scaled != picture)
                {
                    scaled.recycle();
                }
            }
        });
    }
}
