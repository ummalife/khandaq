package com.zoffcc.applications.trifa;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.SurfaceTexture;
import android.media.MediaMetadataRetriever;
import android.util.Log;
import android.util.Size;

import androidx.annotation.NonNull;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageProxy;
import androidx.camera.core.resolutionselector.ResolutionSelector;
import androidx.camera.core.resolutionselector.ResolutionStrategy;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleOwner;
import androidx.lifecycle.LifecycleRegistry;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

/**
 * KHANDAQ (task 30, docs/VIDEO-MESSAGES.md section 2 "Upright"): a circle recorded through the app's own camera path
 * (CircleSource.Camera: CameraX's Preview into the SurfaceTexture of CircleEncoder) stands as CameraX stands the same
 * camera's picture, and is not mirrored. On an emulator started with its synthetic cameras ({@code -camera-back emulated
 * -camera-front emulated}: a drawn scene of a house, never a camera of the computer); the sound is the made-up tone of
 * CircleTestSource, as the emulator runs with no audio. A device without the camera asked for skips.
 *
 * <p>The reference is the camera's own: an ImageAnalysis frame of the same camera (its buffer as the sensor gives it,
 * no transform) turned by CameraX's rotationDegrees, its centre square. The circle's frame at one second is compared
 * with it on a grid of 8 by 8 brightnesses under each of the 8 turns and mirrors: the frame as it is must be the one
 * that matches best, and clearly.
 */
@RunWith(AndroidJUnit4.class)
public class CircleCameraDeviceTest
{
    private static final String TAG = "CircleCameraDeviceTest";
    private static final int GRID = 8;
    private static final Size WANTED = new Size(640, 480);

    private static Context context()
    {
        return InstrumentationRegistry.getInstrumentation().getTargetContext();
    }

    private static void onMain(final Runnable work)
    {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(work);
    }

    @Test
    public void the_back_camera_stands_upright() throws Exception
    {
        check(false);
    }

    @Test
    public void the_front_camera_stands_upright_and_is_not_mirrored() throws Exception
    {
        check(true);
    }

    private static void check(final boolean front) throws Exception
    {
        final Context c = context();
        final ProcessCameraProvider provider = ProcessCameraProvider.getInstance(c).get(20, TimeUnit.SECONDS);
        final CameraSelector selector = front ? CameraSelector.DEFAULT_FRONT_CAMERA : CameraSelector.DEFAULT_BACK_CAMERA;
        assumeTrue("the device has the " + (front ? "front" : "back") + " camera", provider.hasCamera(selector));
        final double[] reference = referenceGrid(provider, selector);
        final File file = record(c, front);
        try
        {
            final double[] circle = fileGrid(file);
            double asItIs = Double.NaN;
            double bestOther = -2.0;
            String bestOtherName = "";
            final StringBuilder said = new StringBuilder();
            for (int turn = 0; turn < 4; turn++)
            {
                for (final boolean mirror : new boolean[]{false, true})
                {
                    final double r = correlation(reference, dihedral(circle, turn, mirror));
                    final String name = (90 * turn) + (mirror ? " mirrored" : "");
                    said.append(String.format(Locale.ROOT, " [%s] %.3f", name, r));
                    if ((turn == 0) && !mirror)
                    {
                        asItIs = r;
                    }
                    else if (r > bestOther)
                    {
                        bestOther = r;
                        bestOtherName = name;
                    }
                }
            }
            Log.i(TAG, (front ? "front" : "back") + " correlations:" + said);
            assertTrue((front ? "front" : "back") + ": the circle as it is matches the camera's upright picture "
                       + "(" + asItIs + ") better than turned or mirrored (" + bestOtherName + " " + bestOther + "):"
                       + said, (asItIs > 0.6) && (asItIs - bestOther > 0.1));
        }
        finally
        {
            file.delete();
        }
    }

    // ---- the reference: CameraX's ImageAnalysis frame turned by its rotationDegrees ----

    /** A lifecycle of the test's own, for the reference frame. */
    private static final class Owner implements LifecycleOwner
    {
        final LifecycleRegistry registry = new LifecycleRegistry(this);

        @NonNull
        @Override
        public Lifecycle getLifecycle()
        {
            return registry;
        }
    }

    private static double[] referenceGrid(final ProcessCameraProvider provider, final CameraSelector selector)
            throws Exception
    {
        final Owner owner = new Owner();
        final ExecutorService frames = Executors.newSingleThreadExecutor();
        final CountDownLatch taken = new CountDownLatch(1);
        final AtomicReference<double[]> grid = new AtomicReference<>();
        final ImageAnalysis analysis = new ImageAnalysis.Builder()
                .setResolutionSelector(new ResolutionSelector.Builder().setResolutionStrategy(new ResolutionStrategy(
                        WANTED, ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build())
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build();
        final int[] seen = {0};
        analysis.setAnalyzer(frames, image -> {
            try
            {
                // Past the first frames, while the exposure settles.
                if ((++seen[0] >= 20) && (grid.get() == null))
                {
                    grid.set(uprightGrid(image));
                    taken.countDown();
                }
            }
            finally
            {
                image.close();
            }
        });
        onMain(() -> {
            owner.registry.setCurrentState(Lifecycle.State.RESUMED);
            provider.bindToLifecycle(owner, selector, analysis);
        });
        try
        {
            assertTrue("the camera gave frames to analyse", taken.await(30, TimeUnit.SECONDS));
        }
        finally
        {
            onMain(() -> {
                provider.unbindAll();
                owner.registry.setCurrentState(Lifecycle.State.DESTROYED);
            });
            frames.shutdown();
        }
        return grid.get();
    }

    /** The brightness grid of the centre square of an analysis frame turned clockwise by its rotationDegrees. */
    private static double[] uprightGrid(final ImageProxy image)
    {
        final int turn = image.getImageInfo().getRotationDegrees();
        final int w = image.getWidth();
        final int h = image.getHeight();
        final ImageProxy.PlaneProxy y = image.getPlanes()[0];
        final ByteBuffer bytes = y.getBuffer();
        final int rowStride = y.getRowStride();
        final int pixelStride = y.getPixelStride();
        final boolean sideways = (turn == 90) || (turn == 270);
        final int uw = sideways ? h : w;
        final int uh = sideways ? w : h;
        final int side = Math.min(uw, uh);
        final int left = (uw - side) / 2;
        final int top = (uh - side) / 2;
        Log.i(TAG, "reference: " + w + " by " + h + ", rotationDegrees " + turn);
        final double[] sums = new double[GRID * GRID];
        final int[] counts = new int[GRID * GRID];
        for (int Y = 0; Y < side; Y += 2)
        {
            for (int X = 0; X < side; X += 2)
            {
                final int ux = left + X;
                final int uy = top + Y;
                // The buffer's pixel the turn put at (ux, uy).
                final int x;
                final int yy;
                switch (turn)
                {
                    case 90:
                        x = uy;
                        yy = h - 1 - ux;
                        break;
                    case 180:
                        x = w - 1 - ux;
                        yy = h - 1 - uy;
                        break;
                    case 270:
                        x = w - 1 - uy;
                        yy = ux;
                        break;
                    default:
                        x = ux;
                        yy = uy;
                        break;
                }
                final int cell = (Y * GRID / side) * GRID + (X * GRID / side);
                sums[cell] += bytes.get(yy * rowStride + x * pixelStride) & 0xff;
                counts[cell]++;
            }
        }
        for (int i = 0; i < sums.length; i++)
        {
            sums[i] /= Math.max(1, counts[i]);
        }
        return sums;
    }

    // ---- the circle, through the app's own camera path ----

    private static File record(final Context c, final boolean front) throws Exception
    {
        final File dir = new File(c.getCacheDir(), "circle-camera-test");
        assertTrue(dir.isDirectory() || dir.mkdirs());
        final File file = new File(dir, VideoMessages.newFileName(new SecureRandom()));
        final CircleEncoder encoder = new CircleEncoder(file, VideoMessages.VIDEO_KBPS, new CircleTestSource(c).sound());
        encoder.start();
        final CircleSource.Camera camera = new CircleSource.Camera(c);
        final CountDownLatch first = new CountDownLatch(1);
        final CircleSource.Sink sink = new CircleSource.Sink()
        {
            @Override
            public SurfaceTexture input(final int width, final int height, final int rotationDegrees)
            {
                Log.i(TAG, "input " + width + " by " + height + ", turn " + rotationDegrees);
                first.countDown();
                return encoder.newInput(width, height, rotationDegrees);
            }

            @Override
            public void rotation(final int width, final int height, final int rotationDegrees)
            {
                Log.i(TAG, "turn for the screen " + rotationDegrees);
                encoder.setRotation(width, height, rotationDegrees);
            }

            @Override
            public void held(final int rotationDegrees)
            {
                Log.i(TAG, "turn as held " + rotationDegrees);
                encoder.setHeldRotation(rotationDegrees);
            }

            @Override
            public void mirrored(final boolean mirrored)
            {
                Log.i(TAG, "the live circle mirrored: " + mirrored);
            }

            @Override
            public void failed()
            {
                Log.i(TAG, "the camera failed");
            }
        };
        onMain(() -> {
            camera.open(sink);
            if (!front)
            {
                // The front camera first, as the recorder opens it; Switch camera for the back one.
                camera.switchCamera();
            }
        });
        try
        {
            assertTrue("the camera asked for its input", first.await(30, TimeUnit.SECONDS));
            final long until = System.currentTimeMillis() + 20_000L;
            while ((encoder.elapsedMs() < 2_500L) && (System.currentTimeMillis() < until))
            {
                Thread.sleep(50L);
            }
            assertTrue("pictures came", encoder.hasPicture());
        }
        finally
        {
            onMain(camera::close);
        }
        final CircleRecorder.Made made = CircleRecorder.finish(encoder, new SecureRandom());
        assertNotNull("a circle was made", made);
        return made.file;
    }

    private static double[] fileGrid(final File file) throws Exception
    {
        final MediaMetadataRetriever r = new MediaMetadataRetriever();
        try
        {
            r.setDataSource(file.getAbsolutePath());
            final Bitmap frame = r.getFrameAtTime(1_500_000L, MediaMetadataRetriever.OPTION_CLOSEST);
            assertNotNull("a frame", frame);
            final int w = frame.getWidth();
            final int h = frame.getHeight();
            final double[] sums = new double[GRID * GRID];
            final int[] counts = new int[GRID * GRID];
            for (int y = 0; y < h; y += 2)
            {
                for (int x = 0; x < w; x += 2)
                {
                    final int p = frame.getPixel(x, y);
                    final int cell = (y * GRID / h) * GRID + (x * GRID / w);
                    sums[cell] += 0.299 * Color.red(p) + 0.587 * Color.green(p) + 0.114 * Color.blue(p);
                    counts[cell]++;
                }
            }
            for (int i = 0; i < sums.length; i++)
            {
                sums[i] /= Math.max(1, counts[i]);
            }
            return sums;
        }
        finally
        {
            r.release();
        }
    }

    // ---- comparing ----

    /** The grid turned clockwise by {@code quarter} quarters, then mirrored left to right when asked. */
    private static double[] dihedral(final double[] g, final int quarter, final boolean mirror)
    {
        final double[] out = new double[g.length];
        for (int row = 0; row < GRID; row++)
        {
            for (int col = 0; col < GRID; col++)
            {
                int r = row;
                int c = col;
                for (int q = 0; q < quarter; q++)
                {
                    // Clockwise: (r, c) goes to (c, GRID - 1 - r).
                    final int nr = c;
                    final int nc = GRID - 1 - r;
                    r = nr;
                    c = nc;
                }
                if (mirror)
                {
                    c = GRID - 1 - c;
                }
                out[r * GRID + c] = g[row * GRID + col];
            }
        }
        return out;
    }

    private static double correlation(final double[] a, final double[] b)
    {
        double ma = 0;
        double mb = 0;
        for (int i = 0; i < a.length; i++)
        {
            ma += a[i];
            mb += b[i];
        }
        ma /= a.length;
        mb /= b.length;
        double ab = 0;
        double aa = 0;
        double bb = 0;
        for (int i = 0; i < a.length; i++)
        {
            ab += (a[i] - ma) * (b[i] - mb);
            aa += (a[i] - ma) * (a[i] - ma);
            bb += (b[i] - mb) * (b[i] - mb);
        }
        return ((aa == 0) || (bb == 0)) ? 0 : ab / Math.sqrt(aa * bb);
    }
}
