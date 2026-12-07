package com.zoffcc.applications.trifa;

import android.graphics.SurfaceTexture;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.opengl.EGLSurface;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;
import android.view.Surface;

import java.io.File;
import java.nio.ByteBuffer;

/**
 * KHANDAQ (task 26): a circle whose encode came out over the cap is made once more at the retry bit rate
 * (docs/VIDEO-MESSAGES.md section 2): its picture decoded into a SurfaceTexture and drawn as it is into a new H.264
 * encoder (CircleGl, the picture already square and upright), its sound copied as it is. Runs on the caller's thread,
 * which must not be the main one; the decoder's frames are told on a thread of its own.
 */
final class CircleReencode
{
    private static final String TAG = "trifa.CircleReencode";
    private static final long WAIT_US = 10_000L;
    private static final long FRAME_WAIT_MS = 2_500L;
    private static final int END_WAITS = 300;

    private final Object frameLock = new Object();
    private boolean frameReady;

    private CircleReencode()
    {
    }

    /** Writes {@code in} again into {@code out} at {@code videoKbps}; false (and {@code out} deleted) on any failure. */
    static boolean run(final File in, final File out, final int videoKbps)
    {
        final boolean ok = new CircleReencode().reencode(in, out, videoKbps);
        if (!ok && out.exists() && !out.delete())
        {
            Log.i(TAG, "reencode: not deleted");
        }
        return ok;
    }

    private boolean reencode(final File in, final File out, final int videoKbps)
    {
        MediaExtractor pictures = null;
        MediaExtractor sound = null;
        MediaCodec decoder = null;
        MediaCodec encoder = null;
        Surface encoderInput = null;
        Surface decoderOutput = null;
        SurfaceTexture texture = null;
        CircleGl egl = null;
        EGLSurface surface = null;
        MediaMuxer muxer = null;
        HandlerThread frames = null;
        boolean muxing = false;
        try
        {
            pictures = new MediaExtractor();
            pictures.setDataSource(in.getAbsolutePath());
            sound = new MediaExtractor();
            sound.setDataSource(in.getAbsolutePath());
            final int videoIndex = track(pictures, "video/");
            final int audioIndex = track(sound, "audio/");
            if (videoIndex < 0)
            {
                return false;
            }
            pictures.selectTrack(videoIndex);
            final MediaFormat inFormat = pictures.getTrackFormat(videoIndex);
            MediaFormat audioFormat = null;
            if (audioIndex >= 0)
            {
                sound.selectTrack(audioIndex);
                audioFormat = sound.getTrackFormat(audioIndex);
            }

            encoder = CircleEncoder.videoEncoder(videoKbps);
            encoderInput = encoder.createInputSurface();
            encoder.start();
            egl = new CircleGl();
            egl.init();
            surface = egl.windowSurface(encoderInput);
            egl.makeCurrent(surface);
            final int name = egl.externalTexture();
            texture = new SurfaceTexture(name);
            frames = new HandlerThread("circle-reencode-frames");
            frames.start();
            texture.setOnFrameAvailableListener(t -> {
                synchronized (frameLock)
                {
                    frameReady = true;
                    frameLock.notifyAll();
                }
            }, new Handler(frames.getLooper()));
            decoderOutput = new Surface(texture);
            decoder = MediaCodec.createDecoderByType(inFormat.getString(MediaFormat.KEY_MIME));
            decoder.configure(inFormat, decoderOutput, null, 0);
            decoder.start();
            muxer = new MediaMuxer(out.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);

            final MediaCodec.BufferInfo decoded = new MediaCodec.BufferInfo();
            final MediaCodec.BufferInfo encoded = new MediaCodec.BufferInfo();
            final float[] st = new float[16];
            int videoTrack = -1;
            int audioTrack = -1;
            boolean inputDone = false;
            boolean decoderDone = false;
            boolean encoderDone = false;
            int waits = 0;
            while (!encoderDone)
            {
                if (!inputDone)
                {
                    final int index = decoder.dequeueInputBuffer(WAIT_US);
                    if (index >= 0)
                    {
                        final ByteBuffer buffer = decoder.getInputBuffer(index);
                        final int size = pictures.readSampleData(buffer, 0);
                        if (size < 0)
                        {
                            decoder.queueInputBuffer(index, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        }
                        else
                        {
                            decoder.queueInputBuffer(index, 0, size, pictures.getSampleTime(), 0);
                            pictures.advance();
                        }
                    }
                }
                if (!decoderDone)
                {
                    final int index = decoder.dequeueOutputBuffer(decoded, WAIT_US);
                    if (index >= 0)
                    {
                        final boolean draw = decoded.size > 0;
                        decoder.releaseOutputBuffer(index, draw);
                        if (draw && awaitFrame())
                        {
                            texture.updateTexImage();
                            texture.getTransformMatrix(st);
                            egl.draw(name, CircleGeometry.multiply(st, CircleGeometry.identity()),
                                     VideoMessages.SIDE_PX, VideoMessages.SIDE_PX);
                            egl.presentationTime(surface, decoded.presentationTimeUs * 1000L);
                            egl.swap(surface);
                        }
                        if ((decoded.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0)
                        {
                            encoder.signalEndOfInputStream();
                            decoderDone = true;
                        }
                    }
                }
                // The encoder's output, waited for only once the decoder has said its last.
                while (true)
                {
                    final int index = encoder.dequeueOutputBuffer(encoded, decoderDone ? WAIT_US : 0L);
                    if (index == MediaCodec.INFO_TRY_AGAIN_LATER)
                    {
                        if (decoderDone && ++waits > END_WAITS)
                        {
                            return false;
                        }
                        break;
                    }
                    if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED)
                    {
                        videoTrack = muxer.addTrack(encoder.getOutputFormat());
                        if (audioFormat != null)
                        {
                            audioTrack = muxer.addTrack(audioFormat);
                        }
                        muxer.start();
                        muxing = true;
                        continue;
                    }
                    if (index < 0)
                    {
                        continue;
                    }
                    final ByteBuffer data = encoder.getOutputBuffer(index);
                    if ((encoded.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0)
                    {
                        encoded.size = 0;
                    }
                    if ((encoded.size > 0) && muxing && (data != null))
                    {
                        data.position(encoded.offset);
                        data.limit(encoded.offset + encoded.size);
                        muxer.writeSampleData(videoTrack, data, encoded);
                    }
                    encoder.releaseOutputBuffer(index, false);
                    if ((encoded.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0)
                    {
                        encoderDone = true;
                        break;
                    }
                }
            }
            if (!muxing)
            {
                return false;
            }
            if (audioTrack >= 0)
            {
                copy(sound, muxer, audioTrack);
            }
            muxer.stop();
            muxing = false;
            return true;
        }
        catch (Exception e)
        {
            Log.i(TAG, "reencode: failed");
            return false;
        }
        finally
        {
            if (decoder != null)
            {
                try
                {
                    decoder.stop();
                }
                catch (RuntimeException ignored)
                {
                    // not started
                }
                decoder.release();
            }
            if (encoder != null)
            {
                try
                {
                    encoder.stop();
                }
                catch (RuntimeException ignored)
                {
                    // not started
                }
                encoder.release();
            }
            if (muxer != null)
            {
                try
                {
                    if (muxing)
                    {
                        muxer.stop();
                    }
                    muxer.release();
                }
                catch (RuntimeException ignored)
                {
                    // nothing more to write
                }
            }
            if (decoderOutput != null)
            {
                decoderOutput.release();
            }
            if (texture != null)
            {
                texture.release();
            }
            if (egl != null)
            {
                egl.makeIdle();
                egl.releaseSurface(surface);
                egl.release();
            }
            if (encoderInput != null)
            {
                encoderInput.release();
            }
            if (frames != null)
            {
                frames.quitSafely();
            }
            if (pictures != null)
            {
                pictures.release();
            }
            if (sound != null)
            {
                sound.release();
            }
        }
    }

    private boolean awaitFrame()
    {
        synchronized (frameLock)
        {
            final long until = System.currentTimeMillis() + FRAME_WAIT_MS;
            while (!frameReady)
            {
                final long left = until - System.currentTimeMillis();
                if (left <= 0)
                {
                    return false;
                }
                try
                {
                    frameLock.wait(left);
                }
                catch (InterruptedException e)
                {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
            frameReady = false;
            return true;
        }
    }

    private static void copy(final MediaExtractor from, final MediaMuxer into, final int track)
    {
        final ByteBuffer buffer = ByteBuffer.allocate(256 * 1024);
        final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        while (true)
        {
            final int size = from.readSampleData(buffer, 0);
            if (size < 0)
            {
                return;
            }
            info.set(0, size, from.getSampleTime(),
                     ((from.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0)
                     ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0);
            into.writeSampleData(track, buffer, info);
            from.advance();
        }
    }

    /** The first track whose type starts with {@code prefix}; -1 for none. */
    static int track(final MediaExtractor extractor, final String prefix)
    {
        for (int i = 0; i < extractor.getTrackCount(); i++)
        {
            final String mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
            if ((mime != null) && mime.startsWith(prefix))
            {
                return i;
            }
        }
        return -1;
    }
}
