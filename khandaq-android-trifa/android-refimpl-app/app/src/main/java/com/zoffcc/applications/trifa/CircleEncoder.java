package com.zoffcc.applications.trifa;

import android.graphics.SurfaceTexture;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.opengl.EGL14;
import android.opengl.EGLSurface;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;
import android.view.Surface;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * KHANDAQ (task 26): writes a circle (docs/VIDEO-MESSAGES.md section 2) with the system's codecs only: H.264 from
 * {@link MediaCodec} on an input Surface, into which OpenGL ES ({@link CircleGl}) draws the centre square of the
 * picture upright and never mirrored (but the front camera's with Mirror video messages on, task 43:
 * {@link #setFileMirrored}), 480 by 480 at 30 frames a second at most; AAC-LC, one channel, from a
 * {@link PcmSource} (the microphone through AudioRecord, or a test's tone); {@link MediaMuxer} into MP4 with no
 * rotation flag and no place. The picture comes through the SurfaceTexture {@link #newInput} gives: the camera
 * (CircleCamera), or a test's made-up frames drawn into it. The file's time starts at its first picture: sound before it
 * is left out.
 *
 * <p>The picture is drawn on a thread of its own, which also draws it into the view on screen ({@link #setPreview});
 * the sound is read and encoded on another. Logs name the step that failed only, never the file.
 */
final class CircleEncoder
{
    private static final String TAG = "trifa.CircleEncoder";
    private static final String VIDEO_MIME = MediaFormat.MIMETYPE_VIDEO_AVC;
    private static final String AUDIO_MIME = MediaFormat.MIMETYPE_AUDIO_AAC;
    /** A frame closer than this to the one before is not written: 30 a second at most, with room for jitter. */
    private static final long FRAME_GAP_NS = 1_000_000_000L / VideoMessages.FPS - 4_000_000L;
    private static final long DRAIN_WAIT_US = 10_000L;
    private static final int END_WAITS = 300;
    private static final int PCM_CHUNK = 1024;

    /** Where the sound comes from: the microphone, or a test's tone. Read on the encoder's own thread. */
    interface PcmSource
    {
        int sampleRate();

        /** Starts it: false when it cannot (the microphone held by another app, or failing). */
        boolean start();

        /** Up to {@code count} 16-bit samples of one channel into {@code buffer}; the number read, below 0 on error. */
        int read(short[] buffer, int count);

        void stop();
    }

    /** What came out. */
    static final class Written
    {
        final File file;
        /** The last picture's time plus one frame, or the end of its sound if later. */
        final long durationMs;
        final long bytes;

        Written(final File file, final long durationMs, final long bytes)
        {
            this.file = file;
            this.durationMs = durationMs;
            this.bytes = bytes;
        }
    }

    private final File out;
    private final int videoKbps;
    private final PcmSource sound;
    private final MediaCodec.BufferInfo videoInfo = new MediaCodec.BufferInfo();

    private HandlerThread thread;
    private Handler gl;
    private CircleGl egl;
    private MediaCodec video;
    private Surface videoInput;
    private EGLSurface encoderSurface = EGL14.EGL_NO_SURFACE;
    private EGLSurface previewSurface = EGL14.EGL_NO_SURFACE;
    private int previewWidth;
    private int previewHeight;
    private SurfaceTexture input;
    private int texture;
    /**
     * KHANDAQ (task 30, docs/VIDEO-MESSAGES.md section 2): the square of the file, turned for how the phone is held,
     * and the square of the live circle, turned for the screen as it stands; the same while nothing says how the phone
     * is held (a made-up source, a phone lying flat from the start). On the drawing thread.
     */
    private float[] crop = CircleGeometry.identity();
    private float[] shownCrop = CircleGeometry.identity();
    private int inputWidth;
    private int inputHeight;
    private int screenTurn;
    /** The turn for how the phone is held; -1 while nothing said it. */
    private int heldTurn = -1;
    /**
     * KHANDAQ (task 43, docs/VIDEO-MESSAGES.md section 2 "Mirror video messages"): whether the file's square is mirrored
     * left to right (CircleMirror.fileMirrored); the live circle's never is here, its view mirrors it. On the drawing
     * thread.
     */
    private boolean fileMirrored;
    private final float[] st = new float[16];

    private MediaCodec aac;
    private Thread soundThread;
    private MediaMuxer muxer;
    private int videoTrack = -1;
    private int audioTrack = -1;
    private boolean muxing;
    private final List<Pending> pending = new ArrayList<>();

    /** System.nanoTime() of the first picture; -1 before it. */
    private volatile long firstNanos = -1L;
    private volatile long lastWrittenNanos = -1L;
    private volatile long lastVideoUs = -1L;
    private volatile long lastAudioUs = -1L;
    private volatile boolean stopping;
    private volatile boolean failed;
    private volatile int frames;

    CircleEncoder(final File out, final int videoKbps, final PcmSource sound)
    {
        this.out = out;
        this.videoKbps = videoKbps;
        this.sound = sound;
    }

    /**
     * Makes the codecs, the muxer and the drawing thread; the sound starts first (the AAC encoder takes the rate it
     * records at, 48 kHz or 44.1) and counts from the first picture.
     */
    void start() throws IOException
    {
        if (!sound.start())
        {
            throw new IOException("sound");
        }
        try
        {
            video = videoEncoder(videoKbps);
            videoInput = video.createInputSurface();
            video.start();
            aac = audioEncoder(sound.sampleRate());
            aac.start();
            muxer = new MediaMuxer(out.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        }
        catch (IOException | RuntimeException e)
        {
            sound.stop();
            release();
            throw new IOException("codecs");
        }
        thread = new HandlerThread("circle-gl");
        thread.start();
        gl = new Handler(thread.getLooper());
        final AtomicReference<Throwable> trouble = new AtomicReference<>();
        runOnGl(() -> {
            try
            {
                egl = new CircleGl();
                egl.init();
                encoderSurface = egl.windowSurface(videoInput);
                egl.makeCurrent(encoderSurface);
            }
            catch (Throwable t)
            {
                trouble.set(t);
            }
        });
        if (trouble.get() != null)
        {
            sound.stop();
            release();
            throw new IOException("gl");
        }
        soundThread = new Thread(this::soundLoop, "circle-sound");
        soundThread.start();
    }

    /**
     * A new picture source of {@code width} by {@code height} that turns {@code rotationDegrees} clockwise to stand
     * upright: the camera's SurfaceRequest, again after a switch of camera. The one before stops being drawn.
     */
    SurfaceTexture newInput(final int width, final int height, final int rotationDegrees)
    {
        final AtomicReference<SurfaceTexture> made = new AtomicReference<>();
        runOnGl(() -> {
            if (egl == null)
            {
                return;
            }
            final int name = egl.externalTexture();
            final SurfaceTexture texture = new SurfaceTexture(name);
            texture.setDefaultBufferSize(width, height);
            final SurfaceTexture before = input;
            final int beforeName = this.texture;
            input = texture;
            this.texture = name;
            turns(width, height, rotationDegrees);
            texture.setOnFrameAvailableListener(t -> onFrame(t), gl);
            if (before != null)
            {
                before.setOnFrameAvailableListener(null);
                before.release();
                egl.deleteTexture(beforeName);
            }
            made.set(texture);
        });
        return made.get();
    }

    /** The turn of the source for the screen changed (CameraX told it again). */
    void setRotation(final int width, final int height, final int rotationDegrees)
    {
        if (gl != null)
        {
            gl.post(() -> turns(width, height, rotationDegrees));
        }
    }

    /**
     * KHANDAQ (task 30): the turn of the source for how the phone is held, level with the horizon (CameraX's turn of
     * the camera for that target rotation): the file's from now on.
     */
    void setHeldRotation(final int rotationDegrees)
    {
        if (gl != null)
        {
            gl.post(() -> {
                heldTurn = CircleGeometry.normalized(rotationDegrees);
                turns(inputWidth, inputHeight, screenTurn);
            });
        }
    }

    /**
     * KHANDAQ (task 43): whether the file is mirrored left to right, from the next picture on: the live circle's mirror
     * with Mirror video messages on (CircleMirror.fileMirrored), told with each camera CameraX binds.
     */
    void setFileMirrored(final boolean mirrored)
    {
        if (gl != null)
        {
            gl.post(() -> {
                fileMirrored = mirrored;
                turns(inputWidth, inputHeight, screenTurn);
            });
        }
    }

    /** The squares of the file and of the live circle, on the drawing thread. */
    private void turns(final int width, final int height, final int screen)
    {
        inputWidth = width;
        inputHeight = height;
        screenTurn = screen;
        shownCrop = CircleGeometry.squareUpright(width, height, screen);
        final int file = CircleGeometry.fileTurn(screen, heldTurn);
        crop = ((file == screen) && !fileMirrored)
               ? shownCrop : CircleGeometry.fileSquare(width, height, file, fileMirrored);
    }

    /** Draws every picture into {@code target} too (the SurfaceTexture of a view on screen); null stops it. */
    void setPreview(final SurfaceTexture target, final int width, final int height)
    {
        runOnGl(() -> {
            if (egl == null)
            {
                return;
            }
            if (previewSurface != EGL14.EGL_NO_SURFACE)
            {
                egl.makeCurrent(encoderSurface);
                egl.releaseSurface(previewSurface);
                previewSurface = EGL14.EGL_NO_SURFACE;
            }
            if (target != null)
            {
                try
                {
                    previewSurface = egl.windowSurface(target);
                    previewWidth = width;
                    previewHeight = height;
                }
                catch (RuntimeException e)
                {
                    Log.i(TAG, "preview: no surface");
                    previewSurface = EGL14.EGL_NO_SURFACE;
                }
            }
        });
    }

    /** How long it has recorded, from its first picture; 0 before it. */
    long elapsedMs()
    {
        final long first = firstNanos;
        return (first < 0) ? 0L : (System.nanoTime() - first) / 1_000_000L;
    }

    /** Whether a picture has come yet. */
    boolean hasPicture()
    {
        return firstNanos >= 0;
    }

    boolean failed()
    {
        return failed;
    }

    /** Ends it: the sound and the picture to their ends, the file closed. Null when nothing good was written. */
    Written finish()
    {
        stopping = true;
        joinSound();
        runOnGl(() -> {
            if (video != null)
            {
                try
                {
                    video.signalEndOfInputStream();
                    drainVideo(true);
                }
                catch (RuntimeException e)
                {
                    Log.i(TAG, "finish: video end failed");
                    failed = true;
                }
            }
        });
        final boolean written = closeMuxer();
        release();
        if (!written || failed || (frames == 0))
        {
            delete();
            return null;
        }
        final long endUs = Math.max(lastVideoUs + 1_000_000L / VideoMessages.FPS, lastAudioUs);
        return new Written(out, Math.max(0L, endUs / 1000L), out.length());
    }

    /** Ends it and deletes what was written. */
    void cancel()
    {
        stopping = true;
        joinSound();
        closeMuxer();
        release();
        delete();
    }

    // ---- the picture, on the drawing thread ----

    private void onFrame(final SurfaceTexture from)
    {
        if (from != input || egl == null)
        {
            return;
        }
        try
        {
            egl.makeCurrent(encoderSurface);
            from.updateTexImage();
            if (stopping)
            {
                return;
            }
            from.getTransformMatrix(st);
            // KHANDAQ (task 30): the buffer as the sensor gave it, without the turn and the mirror the camera wrote into
            // the surface's transform, then CameraX's turn, once.
            final float[] m = CircleGeometry.drawn(st, crop);
            final long now = System.nanoTime();
            if (firstNanos < 0)
            {
                firstNanos = now;
            }
            if ((lastWrittenNanos < 0) || (now - lastWrittenNanos >= FRAME_GAP_NS))
            {
                lastWrittenNanos = now;
                egl.draw(texture, m, VideoMessages.SIDE_PX, VideoMessages.SIDE_PX);
                egl.presentationTime(encoderSurface, now - firstNanos);
                egl.swap(encoderSurface);
                frames++;
                drainVideo(false);
            }
            if (previewSurface != EGL14.EGL_NO_SURFACE)
            {
                egl.makeCurrent(previewSurface);
                egl.draw(texture, (shownCrop == crop) ? m : CircleGeometry.drawn(st, shownCrop), previewWidth,
                         previewHeight);
                egl.swap(previewSurface);
                egl.makeCurrent(encoderSurface);
            }
        }
        catch (RuntimeException e)
        {
            Log.i(TAG, "frame: draw failed");
            failed = true;
        }
    }

    private void drainVideo(final boolean end)
    {
        int waits = 0;
        while (true)
        {
            final int index = video.dequeueOutputBuffer(videoInfo, end ? DRAIN_WAIT_US : 0L);
            if (index == MediaCodec.INFO_TRY_AGAIN_LATER)
            {
                if (!end || ++waits > END_WAITS)
                {
                    return;
                }
            }
            else if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED)
            {
                addTrack(true, video.getOutputFormat());
            }
            else if (index >= 0)
            {
                final ByteBuffer data = video.getOutputBuffer(index);
                if ((videoInfo.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0)
                {
                    videoInfo.size = 0;
                }
                if ((videoInfo.size > 0) && (data != null))
                {
                    lastVideoUs = Math.max(lastVideoUs, videoInfo.presentationTimeUs);
                    write(true, data, videoInfo);
                }
                video.releaseOutputBuffer(index, false);
                if ((videoInfo.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0)
                {
                    return;
                }
            }
        }
    }

    // ---- the sound, on its own thread ----

    private void soundLoop()
    {
        final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        final short[] samples = new short[PCM_CHUNK];
        final int rate = sound.sampleRate();
        long fed = 0L;
        long baseUs = -1L;
        try
        {
            while (!stopping)
            {
                final int n = sound.read(samples, samples.length);
                if (n < 0)
                {
                    Log.i(TAG, "sound: read failed");
                    failed = true;
                    break;
                }
                final long first = firstNanos;
                if ((n == 0) || (first < 0))
                {
                    // Sound before the first picture is left out.
                    continue;
                }
                if (baseUs < 0)
                {
                    final long nowUs = (System.nanoTime() - first) / 1000L;
                    baseUs = Math.max(0L, nowUs - n * 1_000_000L / rate);
                }
                feed(samples, n, baseUs + fed * 1_000_000L / rate, false);
                fed += n;
                drainAudio(info, false);
            }
            feed(samples, 0, baseUs + Math.max(0L, fed) * 1_000_000L / rate, true);
            drainAudio(info, true);
        }
        catch (RuntimeException e)
        {
            Log.i(TAG, "sound: encode failed");
            failed = true;
        }
        finally
        {
            sound.stop();
        }
    }

    private void feed(final short[] samples, final int count, final long ptsUs, final boolean end)
    {
        int at = 0;
        do
        {
            final int index = aac.dequeueInputBuffer(DRAIN_WAIT_US);
            if (index < 0)
            {
                if (stopping && !end)
                {
                    return;
                }
                continue;
            }
            final ByteBuffer buffer = aac.getInputBuffer(index);
            buffer.clear();
            final int room = buffer.remaining() / 2;
            final int take = Math.min(room, count - at);
            for (int i = 0; i < take; i++)
            {
                buffer.putShort(samples[at + i]);
            }
            final long pts = Math.max(0L, ptsUs) + at * 1_000_000L / sound.sampleRate();
            final boolean last = end && (at + take >= count);
            aac.queueInputBuffer(index, 0, take * 2, pts, last ? MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0);
            at += take;
        }
        while (at < count);
    }

    private void drainAudio(final MediaCodec.BufferInfo info, final boolean end)
    {
        int waits = 0;
        while (true)
        {
            final int index = aac.dequeueOutputBuffer(info, end ? DRAIN_WAIT_US : 0L);
            if (index == MediaCodec.INFO_TRY_AGAIN_LATER)
            {
                if (!end || ++waits > END_WAITS)
                {
                    return;
                }
            }
            else if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED)
            {
                addTrack(false, aac.getOutputFormat());
            }
            else if (index >= 0)
            {
                final ByteBuffer data = aac.getOutputBuffer(index);
                if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0)
                {
                    info.size = 0;
                }
                if ((info.size > 0) && (data != null))
                {
                    lastAudioUs = Math.max(lastAudioUs, info.presentationTimeUs);
                    write(false, data, info);
                }
                aac.releaseOutputBuffer(index, false);
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0)
                {
                    return;
                }
            }
        }
    }

    // ---- the muxer, from both threads ----

    private synchronized void addTrack(final boolean isVideo, final MediaFormat format)
    {
        if (muxer == null || muxing)
        {
            return;
        }
        if (isVideo && videoTrack < 0)
        {
            videoTrack = muxer.addTrack(format);
        }
        else if (!isVideo && audioTrack < 0)
        {
            audioTrack = muxer.addTrack(format);
        }
        if (videoTrack >= 0 && audioTrack >= 0)
        {
            muxer.start();
            muxing = true;
            for (final Pending p : pending)
            {
                muxer.writeSampleData(p.video ? videoTrack : audioTrack, p.data, p.info);
            }
            pending.clear();
        }
    }

    private synchronized void write(final boolean isVideo, final ByteBuffer data, final MediaCodec.BufferInfo info)
    {
        if (muxer == null)
        {
            return;
        }
        data.position(info.offset);
        data.limit(info.offset + info.size);
        if (!muxing)
        {
            pending.add(new Pending(isVideo, data, info));
            return;
        }
        muxer.writeSampleData(isVideo ? videoTrack : audioTrack, data, info);
    }

    private synchronized boolean closeMuxer()
    {
        boolean ok = false;
        if (muxer != null)
        {
            try
            {
                if (muxing)
                {
                    muxer.stop();
                    ok = true;
                }
            }
            catch (RuntimeException e)
            {
                Log.i(TAG, "finish: muxer stop failed");
            }
            try
            {
                muxer.release();
            }
            catch (RuntimeException ignored)
            {
                // released already
            }
            muxer = null;
            muxing = false;
        }
        return ok;
    }

    // ---- the end ----

    private void joinSound()
    {
        final Thread t = soundThread;
        if (t != null)
        {
            try
            {
                t.join(5000L);
            }
            catch (InterruptedException e)
            {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void release()
    {
        if (gl != null)
        {
            runOnGl(() -> {
                if (input != null)
                {
                    input.setOnFrameAvailableListener(null);
                    input.release();
                    input = null;
                }
                if (egl != null)
                {
                    egl.makeIdle();
                    egl.releaseSurface(previewSurface);
                    egl.releaseSurface(encoderSurface);
                    previewSurface = EGL14.EGL_NO_SURFACE;
                    encoderSurface = EGL14.EGL_NO_SURFACE;
                    egl.release();
                    egl = null;
                }
            });
            thread.quitSafely();
            gl = null;
        }
        if (video != null)
        {
            try
            {
                video.stop();
            }
            catch (RuntimeException ignored)
            {
                // not started
            }
            video.release();
            video = null;
        }
        if (videoInput != null)
        {
            videoInput.release();
            videoInput = null;
        }
        if (aac != null)
        {
            try
            {
                aac.stop();
            }
            catch (RuntimeException ignored)
            {
                // not started
            }
            aac.release();
            aac = null;
        }
        closeMuxer();
    }

    private void delete()
    {
        if (out.exists() && !out.delete())
        {
            Log.i(TAG, "cancel: not deleted");
        }
    }

    private void runOnGl(final Runnable work)
    {
        final Handler h = gl;
        if (h == null)
        {
            return;
        }
        if (Thread.currentThread() == h.getLooper().getThread())
        {
            work.run();
            return;
        }
        final CountDownLatch done = new CountDownLatch(1);
        if (!h.post(() -> {
            try
            {
                work.run();
            }
            finally
            {
                done.countDown();
            }
        }))
        {
            return;
        }
        try
        {
            done.await(10, TimeUnit.SECONDS);
        }
        catch (InterruptedException e)
        {
            Thread.currentThread().interrupt();
        }
    }

    // ---- the codecs ----

    /** H.264 on an input Surface, 480 square, Baseline at level 3.1 where the encoder takes it, constant bit rate. */
    static MediaCodec videoEncoder(final int kbps) throws IOException
    {
        final MediaCodec codec = MediaCodec.createEncoderByType(VIDEO_MIME);
        try
        {
            codec.configure(videoFormat(kbps, true), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        }
        catch (RuntimeException e)
        {
            // An encoder that refuses the profile or the level takes its own (Baseline or Main, by the system).
            codec.reset();
            codec.configure(videoFormat(kbps, false), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        }
        return codec;
    }

    static MediaFormat videoFormat(final int kbps, final boolean profile)
    {
        final MediaFormat f = MediaFormat.createVideoFormat(VIDEO_MIME, VideoMessages.SIDE_PX, VideoMessages.SIDE_PX);
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        f.setInteger(MediaFormat.KEY_BIT_RATE, kbps * 1000);
        f.setInteger(MediaFormat.KEY_FRAME_RATE, VideoMessages.FPS);
        f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
        f.setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR);
        if (profile)
        {
            f.setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline);
            f.setInteger(MediaFormat.KEY_LEVEL, MediaCodecInfo.CodecProfileLevel.AVCLevel31);
        }
        return f;
    }

    /** AAC-LC, one channel, at 64 kbit/s. */
    static MediaCodec audioEncoder(final int sampleRate) throws IOException
    {
        final MediaCodec codec = MediaCodec.createEncoderByType(AUDIO_MIME);
        codec.configure(audioFormat(sampleRate), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        return codec;
    }

    static MediaFormat audioFormat(final int sampleRate)
    {
        final MediaFormat f = MediaFormat.createAudioFormat(AUDIO_MIME, sampleRate, 1);
        f.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        f.setInteger(MediaFormat.KEY_BIT_RATE, VideoMessages.AUDIO_KBPS * 1000);
        f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16 * 1024);
        return f;
    }

    /** A sample written before both tracks were known: kept until the muxer starts. */
    private static final class Pending
    {
        final boolean video;
        final ByteBuffer data;
        final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();

        Pending(final boolean video, final ByteBuffer from, final MediaCodec.BufferInfo info)
        {
            this.video = video;
            this.data = ByteBuffer.allocate(from.remaining());
            this.data.put(from).flip();
            this.info.set(0, info.size, info.presentationTimeUs, info.flags);
        }
    }
}
