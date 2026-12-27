/**
 * Decode the QR codes of a gallery image (ML Kit).
 * KHANDAQ (parity CNT-03, docs/LINKS.md section 7): every code of the picture, in the order ML Kit gives them, which it
 * does not define, for QrCodes to read. Its size is read first: a picture of more than QrCodes.MAX_PIXELS is refused
 * before it is decoded, and a longer side than QrCodes.MAX_SIDE is scaled down to it (it was decoded whole before).
 * Off the main thread, one picture at a time.
 */
package com.zoffcc.applications.trifa;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;

import com.google.mlkit.vision.barcode.BarcodeScanner;
import com.google.mlkit.vision.barcode.BarcodeScannerOptions;
import com.google.mlkit.vision.barcode.BarcodeScanning;
import com.google.mlkit.vision.barcode.common.Barcode;
import com.google.mlkit.vision.common.InputImage;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import androidx.annotation.Nullable;

public final class QrImageDecoder
{
    public interface Callback
    {
        /** The raw text of every code of the picture, in the order the scanner gave them; none when it holds none. */
        void onSuccess(List<String> texts);

        /** The picture does not read, or it has more than QrCodes.MAX_PIXELS. */
        void onFailure();
    }

    /** One picture at a time, off the main thread. */
    private static final ExecutorService READER = Executors.newSingleThreadExecutor(run -> {
        final Thread thread = new Thread(run, "kq-qr-picture");
        thread.setDaemon(true);
        return thread;
    });

    private QrImageDecoder()
    {
    }

    public static void decodeFromUri(final Context context, final Uri uri, final Callback callback)
    {
        final Context app = context.getApplicationContext();
        READER.execute(() -> {
            final Bitmap picture = pictureOf(app, uri);
            if (picture == null)
            {
                callback.onFailure();
                return;
            }
            final BarcodeScannerOptions options = new BarcodeScannerOptions.Builder()
                    .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                    .build();
            final BarcodeScanner scanner = BarcodeScanning.getClient(options);
            scanner.process(InputImage.fromBitmap(picture, 0))
                    .addOnSuccessListener(barcodes -> callback.onSuccess(textsOf(barcodes)))
                    .addOnFailureListener(e -> callback.onFailure())
                    .addOnCompleteListener(task -> scanner.close());
        });
    }

    /** The raw text of every code, in the order the scanner gave them; a code without one as "", still a code. */
    static ArrayList<String> textsOf(@Nullable final List<Barcode> barcodes)
    {
        final ArrayList<String> texts = new ArrayList<>();
        if (barcodes != null)
        {
            for (final Barcode barcode : barcodes)
            {
                final String text = barcode.getRawValue();
                texts.add(text == null ? "" : text);
            }
        }
        return texts;
    }

    /**
     * The picture to read, or null when it does not read: its size from its header first, a picture of more than
     * QrCodes.MAX_PIXELS refused before it is decoded; then decoded at a power of two (QrCodes.sampleSize) and its
     * longer side scaled down to QrCodes.MAX_SIDE. Turning it upright is not needed: a code is read at any angle.
     */
    @Nullable
    private static Bitmap pictureOf(final Context context, final Uri uri)
    {
        try
        {
            final BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream in = context.getContentResolver().openInputStream(uri))
            {
                if (in == null)
                {
                    return null;
                }
                BitmapFactory.decodeStream(in, null, bounds);
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0
                || QrCodes.tooManyPixels(bounds.outWidth, bounds.outHeight))
            {
                return null;
            }
            final BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = QrCodes.sampleSize(bounds.outWidth, bounds.outHeight);
            final Bitmap decoded;
            try (InputStream in = context.getContentResolver().openInputStream(uri))
            {
                if (in == null)
                {
                    return null;
                }
                decoded = BitmapFactory.decodeStream(in, null, options);
            }
            if (decoded == null)
            {
                return null;
            }
            final int[] within = QrCodes.withinMaxSide(decoded.getWidth(), decoded.getHeight());
            if (within[0] == decoded.getWidth() && within[1] == decoded.getHeight())
            {
                return decoded;
            }
            final Bitmap scaled = Bitmap.createScaledBitmap(decoded, within[0], within[1], true);
            if (scaled != decoded)
            {
                decoded.recycle();
            }
            return scaled;
        }
        catch (IOException | RuntimeException | OutOfMemoryError e)
        {
            return null;
        }
    }
}
