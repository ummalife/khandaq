package com.zoffcc.applications.trifa;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.SurfaceTexture;
import android.os.SystemClock;
import android.util.Log;
import android.view.Surface;

import java.io.File;

/**
 * KHANDAQ (task 26): a made-up source of a circle's picture and sound, debug builds only (src/debug), so that the
 * recorder and its encoder run on an emulator or in a device test without any camera or microphone
 * (docs/VIDEO-MESSAGES.md section 9; the brief: never the emulator's camera). Its picture is a buffer of 640 by 480 that
 * turns 90 degrees clockwise to stand upright, as a phone's back camera held upright gives one: upright, the centre
 * square shows red at its top start, green at its top end, blue at its bottom start and yellow at its bottom end
 * (left to right), with a white dot going round, so a wrong turn or a mirror shows in the file. Its sound is a tone of
 * 440 Hz at 48 kHz, read at the pace of a microphone.
 *
 * <p>It stands in for the camera and the microphone when the file {@link #FLAG} is in the app's files, put there with
 * adb ({@link #installIfAsked}, from AirDemoWorldInstaller at the start of the process).
 */
final class CircleTestSource extends CircleSource
{
    static final String FLAG = "qa-circle-test-source";
    static final int WIDTH = 640;
    static final int HEIGHT = 480;
    static final int ROTATION = 90;
    /** The colours of the upright square's quarters: top start, top end, bottom start, bottom end. */
    static final int[] QUARTERS = {Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW};
    private static final String TAG = "trifa.CircleTestSource";
    private static final long FRAME_MS = 1000L / 30L;

    private volatile boolean open;
    private volatile boolean back;
    private Thread drawing;
    private Sink sink;

    /** From the start of the process: the test source stands in while its flag is in the app's files. */
    static void installIfAsked(final Context context)
    {
        if (new File(context.getFilesDir(), FLAG).isFile())
        {
            CircleSource.testSource = CircleTestSource::new;
            Log.i(TAG, "the test source stands in for the camera and the microphone");
        }
    }

    CircleTestSource(final Context context)
    {
    }

    @Override
    void open(final Sink sink)
    {
        this.sink = sink;
        open = true;
        startDrawing();
    }

    private void startDrawing()
    {
        final Sink to = sink;
        final SurfaceTexture texture = (to == null) ? null : to.input(WIDTH, HEIGHT, ROTATION);
        if (texture == null)
        {
            return;
        }
        to.rotation(WIDTH, HEIGHT, ROTATION);
        // The front camera's picture is shown as a mirror shows it; the back one's is not.
        to.mirrored(!back);
        final Surface surface = new Surface(texture);
        final Thread t = new Thread(() -> draw(surface), "circle-test-frames");
        drawing = t;
        t.start();
    }

    private void draw(final Surface surface)
    {
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Matrix upright = uprightToBuffer();
        final long started = SystemClock.elapsedRealtime();
        int frame = 0;
        try
        {
            while (open && Thread.currentThread() == drawing)
            {
                final Canvas canvas = surface.lockCanvas(null);
                try
                {
                    canvas.drawColor(Color.DKGRAY);
                    canvas.save();
                    canvas.concat(upright);
                    drawUpright(canvas, paint, frame, back);
                    canvas.restore();
                }
                finally
                {
                    surface.unlockCanvasAndPost(canvas);
                }
                frame++;
                final long due = started + frame * FRAME_MS;
                final long wait = due - SystemClock.elapsedRealtime();
                if (wait > 0)
                {
                    Thread.sleep(wait);
                }
            }
        }
        catch (InterruptedException e)
        {
            Thread.currentThread().interrupt();
        }
        catch (RuntimeException e)
        {
            Log.i(TAG, "draw: the surface went");
        }
        finally
        {
            surface.release();
        }
    }

    /**
     * The upright picture (480 by 640, y down) drawn into the buffer (640 by 480) that turns 90 degrees clockwise to
     * stand upright: buffer x = upright y, buffer y = 480 - upright x.
     */
    static Matrix uprightToBuffer()
    {
        final Matrix m = new Matrix();
        m.setValues(new float[]{0f, 1f, 0f, -1f, 0f, HEIGHT, 0f, 0f, 1f});
        return m;
    }

    /** The upright picture: the four quarters of its centre square and a white dot going round. */
    static void drawUpright(final Canvas canvas, final Paint paint, final int frame, final boolean back)
    {
        final float side = HEIGHT;
        final float top = (WIDTH - side) / 2f;
        final float half = side / 2f;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(QUARTERS[0]);
        canvas.drawRect(0f, top, half, top + half, paint);
        paint.setColor(QUARTERS[1]);
        canvas.drawRect(half, top, side, top + half, paint);
        paint.setColor(QUARTERS[2]);
        canvas.drawRect(0f, top + half, half, top + side, paint);
        paint.setColor(QUARTERS[3]);
        canvas.drawRect(half, top + half, side, top + side, paint);
        // A dot going round once in two seconds, black on the back camera, white on the front.
        final double angle = 2 * Math.PI * (frame % 60) / 60.0;
        paint.setColor(back ? Color.BLACK : Color.WHITE);
        canvas.drawCircle(half + (float) (side * 0.3 * Math.cos(angle)),
                          top + half + (float) (side * 0.3 * Math.sin(angle)), side * 0.06f, paint);
    }

    @Override
    void switchCamera()
    {
        back = !back;
        stopDrawing();
        if (open)
        {
            startDrawing();
        }
    }

    @Override
    void close()
    {
        open = false;
        stopDrawing();
        sink = null;
    }

    private void stopDrawing()
    {
        final Thread t = drawing;
        drawing = null;
        if (t != null)
        {
            t.interrupt();
            try
            {
                t.join(1000L);
            }
            catch (InterruptedException e)
            {
                Thread.currentThread().interrupt();
            }
        }
    }

    @Override
    CircleEncoder.PcmSource sound()
    {
        return new Tone();
    }

    /** A tone of 440 Hz, one channel at 48 kHz, read at the pace of a microphone. */
    static final class Tone implements CircleEncoder.PcmSource
    {
        static final int RATE = 48000;
        private long read;
        private long started;

        @Override
        public int sampleRate()
        {
            return RATE;
        }

        @Override
        public boolean start()
        {
            started = SystemClock.elapsedRealtime();
            read = 0L;
            return true;
        }

        @Override
        public int read(final short[] buffer, final int count)
        {
            final long due = started + (read + count) * 1000L / RATE;
            final long wait = due - SystemClock.elapsedRealtime();
            if (wait > 0)
            {
                try
                {
                    Thread.sleep(wait);
                }
                catch (InterruptedException e)
                {
                    Thread.currentThread().interrupt();
                    return -1;
                }
            }
            for (int i = 0; i < count; i++)
            {
                buffer[i] = (short) (8000 * Math.sin(2 * Math.PI * 440.0 * (read + i) / RATE));
            }
            read += count;
            return count;
        }

        @Override
        public void stop()
        {
        }
    }
}
