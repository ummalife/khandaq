package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.Log;
import android.view.View;

import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import com.google.zxing.WriterException;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import com.google.zxing.qrcode.encoder.ByteMatrix;
import com.google.zxing.qrcode.encoder.Encoder;

import org.khandaq.messenger.R;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * KHANDAQ (task 20, docs/DESIGN-my-profile.md section 4): a QR code drawn by the view itself, dark modules on a white
 * card in both themes. Every module is the same whole number of pixels, at least {@code kq_size_qr_module_min}, with a
 * quiet zone of at least four modules; the rest of the side goes to the white margin, so no module blurs into the next
 * at any density. A code that needs more room than the side it is given grows instead of shrinking.
 * <p>
 * The symbol is the one {@link ProfileContentFragment#encodeAsBitmap} makes: byte mode at level L, zxing's default
 * without hints (F6 keeps each client's level).
 */
final class AirQrView extends View
{
    private static final String TAG = "trifa.AirQrView";
    /** The white zone round the code, in modules, as the QR specification asks. */
    static final int QUIET_MODULES = 4;
    static final ErrorCorrectionLevel LEVEL = ErrorCorrectionLevel.L;
    private static final AtomicBoolean WARMED = new AtomicBoolean(false);
    /** What warmUp runs on its thread: a code made once, which readies zxing; a test sets its own. */
    @VisibleForTesting
    static volatile Runnable warm = () -> encode("KQ", LEVEL);

    private final Paint paint = new Paint();
    private final RectF card = new RectF();
    private final float radius;
    private final int moduleMin;
    private int side;
    @Nullable
    private ByteMatrix modules;
    @Nullable
    private String text;
    /**
     * The level of error correction: {@link #LEVEL} for the codes of people and groups; M for the code of an appearance
     * (task 16, stage 5: its limit of 660 characters is that of version 20 at M).
     */
    private ErrorCorrectionLevel level = LEVEL;

    AirQrView(final Context context)
    {
        super(context);
        final Resources res = context.getResources();
        radius = res.getDimension(R.dimen.kq_radius_card);
        moduleMin = Math.max(1, res.getDimensionPixelSize(R.dimen.kq_size_qr_module_min));
        side = res.getDimensionPixelSize(R.dimen.kq_size_qr_compact);
        // A QR code is never mirrored: it reads the same in every language.
        setLayoutDirection(LAYOUT_DIRECTION_LTR);
        paint.setAntiAlias(false);
        paint.setStyle(Paint.Style.FILL);
    }

    /** The code of {@code payload}, or none (an empty white card) when it is null or cannot be encoded. */
    void setText(@Nullable final String payload)
    {
        if (payload == null ? text == null : payload.equals(text))
        {
            return;
        }
        text = payload;
        modules = payload == null ? null : encode(payload, level);
        requestLayout();
        invalidate();
    }

    /** The level of error correction of the code; the code is made again at it. */
    void setLevel(final ErrorCorrectionLevel next)
    {
        if (next == level)
        {
            return;
        }
        level = next;
        modules = text == null ? null : encode(text, level);
        requestLayout();
        invalidate();
    }

    @Nullable
    String text()
    {
        return modules == null ? null : text;
    }

    /** The side the view asks for, in pixels: {@code kq_size_qr_compact} at first. */
    void setSide(final int pixels)
    {
        side = pixels;
        requestLayout();
        invalidate();
    }

    /** The modules of the code across, without the quiet zone; 0 without a code. */
    int moduleCount()
    {
        return modules == null ? 0 : modules.getWidth();
    }

    /**
     * KHANDAQ (ANR, 17.12.2026): zxing readied off the main thread at the start (MainApplication.onCreate). The first
     * code it made took 316 ms on the main thread there, in the class of StringUtils, which looks up the ICU charsets
     * (the emulator walk 10, the first look of one's own code). Once a process, on a thread of its own; a code made on
     * the main thread meanwhile waits for it at most.
     */
    static void warmUp()
    {
        if (WARMED.getAndSet(true))
        {
            return;
        }
        final Thread readying = new Thread(() -> {
            try
            {
                warm.run();
            }
            catch (Throwable e)
            {
                Log.i(TAG, "warmUp:EE:" + e.getMessage());
            }
        }, "kq-qr-warm");
        readying.setDaemon(true);
        readying.setPriority(Thread.MIN_PRIORITY);
        readying.start();
    }

    /** The symbol of {@code payload} at {@link #LEVEL}, or null when it does not fit a QR code. */
    @Nullable
    static ByteMatrix encode(final String payload)
    {
        return encode(payload, LEVEL);
    }

    /** The symbol of {@code payload} at {@code level}, or null when it does not fit a QR code. */
    @Nullable
    static ByteMatrix encode(final String payload, final ErrorCorrectionLevel level)
    {
        try
        {
            return Encoder.encode(payload, level).getMatrix();
        }
        catch (WriterException | IllegalArgumentException e)
        {
            Log.i(TAG, "encode:EE:" + e.getMessage());
            return null;
        }
    }

    /** Whole pixels a module for {@code modules} across in {@code sidePixels}, quiet zone included; at least 1. */
    static int modulePixels(final int modules, final int sidePixels)
    {
        final int span = modules + 2 * QUIET_MODULES;
        return Math.max(1, sidePixels / Math.max(1, span));
    }

    /** The side for {@code modules} across: {@code wanted}, or larger when a module would fall under {@code least}. */
    static int sideFor(final int modules, final int wanted, final int least)
    {
        if (modules <= 0)
        {
            return wanted;
        }
        return Math.max(wanted, (modules + 2 * QUIET_MODULES) * least);
    }

    @Override
    protected void onMeasure(final int widthMeasureSpec, final int heightMeasureSpec)
    {
        final int wanted = sideFor(moduleCount(), side, moduleMin);
        setMeasuredDimension(wanted, wanted);
    }

    @Override
    protected void onDraw(final Canvas canvas)
    {
        final Context context = getContext();
        paint.setAntiAlias(true);
        paint.setColor(AirUi.color(context, R.color.kq_fixed_white));
        card.set(0, 0, getWidth(), getHeight());
        canvas.drawRoundRect(card, radius, radius, paint);
        final ByteMatrix code = modules;
        if (code == null)
        {
            return;
        }
        paint.setAntiAlias(false);
        paint.setColor(AirUi.color(context, R.color.kq_fixed_black));
        final int count = code.getWidth();
        final int module = modulePixels(count, Math.min(getWidth(), getHeight()));
        final int left = (getWidth() - module * count) / 2;
        final int top = (getHeight() - module * count) / 2;
        for (int y = 0; y < count; y++)
        {
            for (int x = 0; x < count; x++)
            {
                if (code.get(x, y) == 1)
                {
                    canvas.drawRect(left + x * module, top + y * module, left + (x + 1) * module,
                                    top + (y + 1) * module, paint);
                }
            }
        }
    }
}
