package com.zoffcc.applications.trifa;

import android.graphics.SurfaceTexture;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.media.MediaMuxer;
import android.opengl.EGLSurface;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;
import android.view.Surface;

import androidx.annotation.Nullable;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.regex.Pattern;

/**
 * KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8): a video the camera recorded for a chat here goes fitted into
 * the box of Camera quality (CameraQuality.videoBox), 1280 by 720 for HD or 1920 by 1080 for Full HD either way it
 * stands, at that quality's rate, as the desktop records one (MED-07). One inside the box goes as it is unless its rate
 * is over the quality's by more than a quarter. The phone's camera app records at its own size, often larger: the
 * video is decoded into a SurfaceTexture and drawn at the new size into an H.264 encoder (CircleGl, as CircleReencode
 * does for a circle), its sound copied as it is, its turn kept as the flag of the file. Runs on the thread of the copy
 * that sends it (OutgoingFilePreparation.copy), which shows its bar and its Cancel; never on the main thread.
 */
final class VideoShrink
{
    private static final String TAG = "trifa.VideoShrink";
    /** A video inside the box is made again only when its rate is over the quality's by more than this share. */
    static final int RATE_MARGIN_PERCENT = 25;
    private static final String MIME = MediaFormat.MIMETYPE_VIDEO_AVC;
    private static final int FPS = 30;
    private static final long WAIT_US = 10_000L;
    private static final long FRAME_WAIT_MS = 2_500L;
    private static final int END_WAITS = 300;
    /** The name the camera of a chat and of a group gives a video (open_camera_capture), in tmpdir. */
    private static final Pattern RECORDED = Pattern.compile("VID_[0-9]+\\.mp4");

    private final Object frameLock = new Object();
    private boolean frameReady;

    private VideoShrink()
    {
    }

    /** Whether {@code address} is a video the camera recorded for a chat here: our provider's VID_ file in tmpdir. */
    static boolean recordedHere(@Nullable final String address)
    {
        final String prefix = "content://" + KhandaqProviders.STD_FILE_PROVIDER + "/tmpdir/";
        return (address != null) && address.startsWith(prefix)
               && RECORDED.matcher(address.substring(prefix.length())).matches();
    }

    /**
     * The size a video of {@code width} by {@code height} is made at to fit {@code box} (its long side, its short
     * side) either way it stands, its proportions kept, each side even; its own size when it fits.
     */
    static int[] fit(final int width, final int height, final int[] box)
    {
        final int longSide = Math.max(width, height);
        final int shortSide = Math.min(width, height);
        final double scale = Math.min((double) box[0] / longSide, (double) box[1] / shortSide);
        if (scale >= 1.0)
        {
            return new int[]{width, height};
        }
        return new int[]{even(width * scale), even(height * scale)};
    }

    private static int even(final double side)
    {
        return Math.max(2, ((int) Math.round(side)) & ~1);
    }

    /**
     * Whether a video recorded here is made again: larger than {@code box}, or inside it at a rate over {@code kbps}
     * by more than RATE_MARGIN_PERCENT ({@code bytes} over {@code durationMs}, its sound in it). One whose size or
     * length cannot be read goes as it is.
     */
    static boolean needed(final int width, final int height, final long durationMs, final long bytes, final int[] box,
                          final int kbps)
    {
        if ((width <= 0) || (height <= 0))
        {
            return false;
        }
        final int[] size = fit(width, height, box);
        if ((size[0] != width) || (size[1] != height))
        {
            return true;
        }
        // bytes * 8 / ms is kbit/s; compared without dividing.
        return (durationMs > 0L) && (bytes * 8L * 100L > (long) kbps * (100L + RATE_MARGIN_PERCENT) * durationMs);
    }

    /** What the file says of its picture before it is decoded. */
    private static final class Facts
    {
        int width;
        int height;
        int rotation;
        long durationMs;
    }

    @Nullable
    private static Facts facts(final File file)
    {
        final MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try
        {
            retriever.setDataSource(file.getAbsolutePath());
            final Facts facts = new Facts();
            facts.width = number(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
            facts.height = number(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
            facts.rotation = number(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION));
            facts.durationMs = number(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
            if ((facts.rotation % 90) != 0)
            {
                facts.rotation = 0;
            }
            facts.rotation = ((facts.rotation % 360) + 360) % 360;
            return facts;
        }
        catch (RuntimeException e)
        {
            Log.i(TAG, "facts: not read");
            return null;
        }
        finally
        {
            try
            {
                retriever.release();
            }
            catch (Exception ignored)
            {
                // released
            }
        }
    }

    private static int number(@Nullable final String text)
    {
        try
        {
            return (text == null) ? 0 : Integer.parseInt(text.trim());
        }
        catch (NumberFormatException e)
        {
            return 0;
        }
    }

    /**
     * {@code part}, a video recorded here, made again in place at {@code box} and {@code kbps} when {@link #needed};
     * its progress said through {@code job} and {@code progress}. It stays as it was when it is not needed, when the
     * phone cannot make it again, and on a Cancel (the copy then ends as cancelled).
     */
    static void fitInPlace(final File part, final int[] box, final int kbps,
                           @Nullable final OutgoingFilePreparation.Job job,
                           @Nullable final OutgoingFilePreparation.ProgressListener progress)
    {
        final Facts facts = facts(part);
        if ((facts == null) || !needed(facts.width, facts.height, facts.durationMs, part.length(), box, kbps))
        {
            return;
        }
        final int[] size = fit(facts.width, facts.height, box);
        final long total = ((job != null) && (job.expectedBytes > 0L)) ? job.expectedBytes : part.length();
        final File smaller = new File(part.getParentFile(), part.getName() + ".small");
        try
        {
            if (new VideoShrink().run(part, smaller, size, kbps, facts, total, job, progress))
            {
                Files.move(smaller.toPath(), part.toPath(), StandardCopyOption.REPLACE_EXISTING,
                           StandardCopyOption.ATOMIC_MOVE);
                Log.i(TAG, "fitInPlace: " + facts.width + "x" + facts.height + " made " + size[0] + "x" + size[1]);
            }
        }
        catch (IOException | RuntimeException e)
        {
            Log.i(TAG, "fitInPlace: kept as it was");
        }
        finally
        {
            if (smaller.exists() && !smaller.delete())
            {
                Log.i(TAG, "fitInPlace: not deleted");
            }
        }
    }

    private static MediaFormat format(final int[] size, final int kbps, final int fps)
    {
        final MediaFormat f = MediaFormat.createVideoFormat(MIME, size[0], size[1]);
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        f.setInteger(MediaFormat.KEY_BIT_RATE, kbps * 1000);
        f.setInteger(MediaFormat.KEY_FRAME_RATE, fps);
        f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
        return f;
    }

    /** The frame rate the file gives its picture, else 30; between 1 and 60. */
    private static int fps(final MediaFormat format)
    {
        int fps = FPS;
        try
        {
            if (format.containsKey(MediaFormat.KEY_FRAME_RATE))
            {
                fps = format.getInteger(MediaFormat.KEY_FRAME_RATE);
            }
        }
        catch (RuntimeException e)
        {
            try
            {
                fps = Math.round(format.getFloat(MediaFormat.KEY_FRAME_RATE));
            }
            catch (RuntimeException ignored)
            {
                fps = FPS;
            }
        }
        return Math.max(1, Math.min(60, fps));
    }

    private boolean cancelled(@Nullable final OutgoingFilePreparation.Job job)
    {
        if ((job != null) && job.isCancelled())
        {
            Log.i(TAG, "run: cancelled");
            return true;
        }
        return false;
    }

    private boolean run(final File in, final File out, final int[] size, final int kbps, final Facts facts,
                        final long total, @Nullable final OutgoingFilePreparation.Job job,
                        @Nullable final OutgoingFilePreparation.ProgressListener progress)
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
            final int videoIndex = CircleReencode.track(pictures, "video/");
            final int audioIndex = CircleReencode.track(sound, "audio/");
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
            final long durationUs = Math.max(1L, facts.durationMs * 1000L);

            encoder = MediaCodec.createEncoderByType(MIME);
            encoder.configure(format(size, kbps, fps(inFormat)), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            encoderInput = encoder.createInputSurface();
            encoder.start();
            egl = new CircleGl();
            egl.init();
            surface = egl.windowSurface(encoderInput);
            egl.makeCurrent(surface);
            final int name = egl.externalTexture();
            texture = new SurfaceTexture(name);
            frames = new HandlerThread("video-shrink-frames");
            frames.start();
            texture.setOnFrameAvailableListener(t -> {
                synchronized (frameLock)
                {
                    frameReady = true;
                    frameLock.notifyAll();
                }
            }, new Handler(frames.getLooper()));
            decoderOutput = new Surface(texture);
            // The turn stays the flag of the file (setOrientationHint below): a decoder told it would turn the
            // picture on its way into the texture as well.
            inFormat.setInteger(MediaFormat.KEY_ROTATION, 0);
            decoder = MediaCodec.createDecoderByType(inFormat.getString(MediaFormat.KEY_MIME));
            decoder.configure(inFormat, decoderOutput, null, 0);
            decoder.start();
            muxer = new MediaMuxer(out.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            muxer.setOrientationHint(facts.rotation);

            final MediaCodec.BufferInfo decoded = new MediaCodec.BufferInfo();
            final MediaCodec.BufferInfo encoded = new MediaCodec.BufferInfo();
            final MediaCodec.BufferInfo heard = new MediaCodec.BufferInfo();
            final ByteBuffer soundBuffer = ByteBuffer.allocate(256 * 1024);
            final float[] st = new float[16];
            int videoTrack = -1;
            int audioTrack = -1;
            boolean inputDone = false;
            boolean decoderDone = false;
            boolean encoderDone = false;
            int waits = 0;
            while (!encoderDone)
            {
                if (cancelled(job))
                {
                    return false;
                }
                if (!inputDone)
                {
                    final int index = decoder.dequeueInputBuffer(WAIT_US);
                    if (index >= 0)
                    {
                        final ByteBuffer buffer = decoder.getInputBuffer(index);
                        final int read = (buffer == null) ? -1 : pictures.readSampleData(buffer, 0);
                        if (read < 0)
                        {
                            decoder.queueInputBuffer(index, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        }
                        else
                        {
                            decoder.queueInputBuffer(index, 0, read, pictures.getSampleTime(), 0);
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
                            egl.draw(name, st, size[0], size[1]);
                            egl.presentationTime(surface, decoded.presentationTimeUs * 1000L);
                            egl.swap(surface);
                            tell(job, progress, decoded.presentationTimeUs, durationUs, total);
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
                        if (decoderDone && (++waits > END_WAITS))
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
                        // The sound up to this picture, so that the two stay woven in the file.
                        if (audioTrack >= 0)
                        {
                            sound(sound, muxer, audioTrack, soundBuffer, heard, encoded.presentationTimeUs);
                        }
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
                sound(sound, muxer, audioTrack, soundBuffer, heard, Long.MAX_VALUE);
            }
            muxer.stop();
            muxing = false;
            return true;
        }
        catch (Exception e)
        {
            Log.i(TAG, "run: failed");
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

    /** How far the picture is, as the bar of the copy shows it: the same share of {@code total}, its bytes. */
    private static void tell(@Nullable final OutgoingFilePreparation.Job job,
                             @Nullable final OutgoingFilePreparation.ProgressListener progress, final long atUs,
                             final long durationUs, final long total)
    {
        if (job == null)
        {
            return;
        }
        final double share = Math.max(0.0, Math.min(1.0, (double) atUs / durationUs));
        final long bytes = (long) (share * total);
        job.setCopiedBytes(bytes);
        if (progress != null)
        {
            progress.copied(bytes);
        }
    }

    /** The samples of the sound up to {@code untilUs}, copied as they are. */
    private static void sound(final MediaExtractor from, final MediaMuxer into, final int track,
                              final ByteBuffer buffer, final MediaCodec.BufferInfo info, final long untilUs)
    {
        while (true)
        {
            final long at = from.getSampleTime();
            if ((at < 0L) || (at > untilUs))
            {
                return;
            }
            buffer.clear();
            final int size = from.readSampleData(buffer, 0);
            if (size < 0)
            {
                return;
            }
            info.set(0, size, at, ((from.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0)
                                  ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0);
            into.writeSampleData(track, buffer, info);
            from.advance();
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
}
