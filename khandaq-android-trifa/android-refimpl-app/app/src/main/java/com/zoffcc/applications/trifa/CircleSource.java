package com.zoffcc.applications.trifa;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.SurfaceTexture;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.hardware.display.DisplayManager;
import android.util.Log;
import android.util.Size;
import android.view.Display;
import android.view.OrientationEventListener;
import android.view.Surface;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.camera.core.Camera;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.CameraState;
import androidx.camera.core.Preview;
import androidx.camera.core.resolutionselector.ResolutionSelector;
import androidx.camera.core.resolutionselector.ResolutionStrategy;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleOwner;
import androidx.lifecycle.LifecycleRegistry;

import com.google.common.util.concurrent.ListenableFuture;

import java.util.concurrent.Executor;

/**
 * KHANDAQ (task 26): where a circle's picture and sound come from (docs/VIDEO-MESSAGES.md section 1). On a phone, the
 * camera through the CameraX the app already links (camera-camera2, camera-lifecycle; never camera-video) and the
 * microphone through AudioRecord. The camera is opened when a recording starts and released the moment it ends: it is
 * bound to a lifecycle of its own, never to the conversation's. A debug build's test source (src/debug) may stand in for
 * both through {@link #testSource}, so that the recorder is used on an emulator without its camera.
 */
abstract class CircleSource
{
    /** What a source hands its picture to: the encoder's input (CircleEncoder.newInput). */
    interface Sink
    {
        /** A SurfaceTexture to draw a picture of this size into, which turns {@code rotationDegrees} to stand up. */
        @Nullable
        SurfaceTexture input(int width, int height, int rotationDegrees);

        /** The turn of the picture for the screen as it stands changed. */
        void rotation(int width, int height, int rotationDegrees);

        /**
         * KHANDAQ (task 30, docs/VIDEO-MESSAGES.md section 2): the turn of the picture for how the phone is held, level
         * with the horizon: the file's. Until it is said the file takes the screen's; a sink that writes no file (a
         * device test of the picture alone) may pass it over.
         */
        default void held(final int rotationDegrees)
        {
        }

        /** Whether the view on screen shows the picture mirrored (the front camera, as a mirror). */
        void mirrored(boolean mirrored);

        /** The camera is held by another app, or failed. */
        void failed();
    }

    /**
     * The source a debug build uses instead of the camera and the microphone, set only by src/debug (never in a
     * release build, where no class sets it).
     */
    @Nullable
    static volatile Factory testSource = null;

    interface Factory
    {
        CircleSource make(Context context);
    }

    /** The camera and the microphone, or a debug build's test source. */
    static CircleSource forRecording(final Context context)
    {
        final Factory test = testSource;
        return (test != null) ? test.make(context) : new Camera(context);
    }

    /** Opens the picture: frames go to {@code sink} until {@link #close}. */
    abstract void open(Sink sink);

    /** The front camera and the back one, turn by turn; the recording goes on. */
    abstract void switchCamera();

    /** Releases the camera at once. */
    abstract void close();

    /** The sound of the recording. */
    abstract CircleEncoder.PcmSource sound();

    // ---- the camera ----

    /** The front camera first; the back one on Switch camera. */
    static final class Camera extends CircleSource implements LifecycleOwner
    {
        private static final String TAG = "trifa.CircleCamera";
        /** The picture asked for: 640 by 480, whose centre square is the 480 of the file. */
        private static final Size WANTED = new Size(640, 480);

        private final Context context;
        private final LifecycleRegistry lifecycle = new LifecycleRegistry(this);
        private final Executor main;
        @Nullable
        private ProcessCameraProvider provider;
        @Nullable
        private Preview preview;
        @Nullable
        private androidx.camera.core.Camera bound;
        @Nullable
        private Sink sink;
        private boolean front = true;
        private boolean closed;
        /**
         * KHANDAQ (task 30): how the phone is held while it records, as a target rotation; -1 until the sensor says it
         * (and kept while the phone lies flat).
         */
        private int heldRotation = -1;
        @Nullable
        private OrientationEventListener orientation;

        Camera(final Context context)
        {
            this.context = context.getApplicationContext();
            this.main = ContextCompat.getMainExecutor(this.context);
        }

        /** The rotation of the screen as it stands now, ROTATION_0 when it cannot be read. */
        private int screenRotation()
        {
            final DisplayManager displays = (DisplayManager) context.getSystemService(Context.DISPLAY_SERVICE);
            final Display display = (displays == null) ? null : displays.getDisplay(Display.DEFAULT_DISPLAY);
            return (display == null) ? Surface.ROTATION_0 : display.getRotation();
        }

        /**
         * KHANDAQ (task 30, docs/VIDEO-MESSAGES.md section 2): while it records, the file stands as the phone is held,
         * level with the horizon (CameraX's turn of the camera for that target rotation), and the live circle as the
         * screen stands (the Preview's target rotation follows the screen's).
         */
        private void followHowItIsHeld()
        {
            final OrientationEventListener listener = new OrientationEventListener(context)
            {
                @Override
                public void onOrientationChanged(final int degrees)
                {
                    if (closed)
                    {
                        return;
                    }
                    final Preview shown = preview;
                    final int screen = screenRotation();
                    if ((shown != null) && (shown.getTargetRotation() != screen))
                    {
                        shown.setTargetRotation(screen);
                    }
                    final int held = CircleGeometry.heldRotation(degrees);
                    if ((held >= 0) && (held != heldRotation))
                    {
                        heldRotation = held;
                        tellHeld();
                    }
                }
            };
            if (listener.canDetectOrientation())
            {
                listener.enable();
                orientation = listener;
            }
        }

        /** The turn of the bound camera for how the phone is held, to the file. */
        private void tellHeld()
        {
            final Sink to = sink;
            final androidx.camera.core.Camera camera = bound;
            if ((to != null) && (camera != null) && (heldRotation >= 0))
            {
                to.held(camera.getCameraInfo().getSensorRotationDegrees(heldRotation));
            }
        }

        @NonNull
        @Override
        public Lifecycle getLifecycle()
        {
            return lifecycle;
        }

        @Override
        void open(final Sink sink)
        {
            this.sink = sink;
            lifecycle.setCurrentState(Lifecycle.State.RESUMED);
            followHowItIsHeld();
            final ListenableFuture<ProcessCameraProvider> future = ProcessCameraProvider.getInstance(context);
            future.addListener(() -> {
                try
                {
                    provider = future.get();
                    bind();
                }
                catch (Exception e)
                {
                    Log.i(TAG, "open: no camera provider");
                    fail();
                }
            }, main);
        }

        private void bind()
        {
            if (closed || provider == null)
            {
                return;
            }
            if (preview != null)
            {
                provider.unbind(preview);
            }
            final Preview made = new Preview.Builder()
                    .setTargetRotation(screenRotation())
                    .setResolutionSelector(new ResolutionSelector.Builder()
                                                   .setResolutionStrategy(new ResolutionStrategy(
                                                           WANTED,
                                                           ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                                                   .build())
                    .build();
            made.setSurfaceProvider(main, request -> {
                final Sink to = sink;
                final Size size = request.getResolution();
                final SurfaceTexture texture = (to == null || closed)
                                               ? null : to.input(size.getWidth(), size.getHeight(), 0);
                if (texture == null)
                {
                    request.willNotProvideSurface();
                    return;
                }
                request.setTransformationInfoListener(main, info -> {
                    final Sink now = sink;
                    if (now != null)
                    {
                        now.rotation(size.getWidth(), size.getHeight(), info.getRotationDegrees());
                        now.mirrored(info.isMirroring());
                    }
                });
                final Surface surface = new Surface(texture);
                request.provideSurface(surface, main, result -> surface.release());
            });
            preview = made;
            try
            {
                final androidx.camera.core.Camera camera = provider.bindToLifecycle(
                        this, front ? CameraSelector.DEFAULT_FRONT_CAMERA : CameraSelector.DEFAULT_BACK_CAMERA, made);
                bound = camera;
                // The other camera turns another way for the same hold.
                tellHeld();
                camera.getCameraInfo().getCameraState().observe(this, state -> {
                    if (state.getError() != null
                        && state.getError().getType() == CameraState.ErrorType.CRITICAL)
                    {
                        Log.i(TAG, "camera: failed");
                        fail();
                    }
                    else if (state.getError() != null
                             && state.getError().getCode() == CameraState.ERROR_CAMERA_IN_USE)
                    {
                        Log.i(TAG, "camera: in use");
                        fail();
                    }
                });
            }
            catch (Exception e)
            {
                Log.i(TAG, "bind: failed");
                fail();
            }
        }

        private void fail()
        {
            final Sink to = sink;
            if (to != null && !closed)
            {
                to.failed();
            }
        }

        @Override
        void switchCamera()
        {
            if (closed)
            {
                return;
            }
            front = !front;
            bind();
        }

        @Override
        void close()
        {
            closed = true;
            sink = null;
            if (orientation != null)
            {
                orientation.disable();
                orientation = null;
            }
            bound = null;
            if (provider != null && preview != null)
            {
                provider.unbind(preview);
            }
            preview = null;
            lifecycle.setCurrentState(Lifecycle.State.DESTROYED);
        }

        @Override
        CircleEncoder.PcmSource sound()
        {
            return new Microphone();
        }
    }

    // ---- the microphone ----

    /** One channel at 48 kHz, or 44.1 where the phone records only that (section 2). */
    static final class Microphone implements CircleEncoder.PcmSource
    {
        private static final int[] RATES = {48000, 44100};
        @Nullable
        private AudioRecord record;
        private int rate = RATES[0];

        @Override
        public int sampleRate()
        {
            return rate;
        }

        @SuppressLint("MissingPermission")
        @Override
        public boolean start()
        {
            for (final int r : RATES)
            {
                final int min = AudioRecord.getMinBufferSize(r, AudioFormat.CHANNEL_IN_MONO,
                                                             AudioFormat.ENCODING_PCM_16BIT);
                if (min <= 0)
                {
                    continue;
                }
                try
                {
                    final AudioRecord made = new AudioRecord(MediaRecorder.AudioSource.CAMCORDER, r,
                                                             AudioFormat.CHANNEL_IN_MONO,
                                                             AudioFormat.ENCODING_PCM_16BIT, Math.max(min, 8192) * 2);
                    if (made.getState() != AudioRecord.STATE_INITIALIZED)
                    {
                        made.release();
                        continue;
                    }
                    made.startRecording();
                    if (made.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING)
                    {
                        made.release();
                        continue;
                    }
                    record = made;
                    rate = r;
                    return true;
                }
                catch (RuntimeException e)
                {
                    Log.i("trifa.CircleMicrophone", "start: failed");
                }
            }
            return false;
        }

        @Override
        public int read(final short[] buffer, final int count)
        {
            final AudioRecord r = record;
            return (r == null) ? -1 : r.read(buffer, 0, count);
        }

        @Override
        public void stop()
        {
            final AudioRecord r = record;
            record = null;
            if (r != null)
            {
                try
                {
                    r.stop();
                }
                catch (RuntimeException ignored)
                {
                    // never started
                }
                r.release();
            }
        }
    }
}
