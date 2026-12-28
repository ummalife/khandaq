package com.zoffcc.applications.trifa;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.media.MediaMuxer;
import android.opengl.EGLSurface;
import android.opengl.GLES20;
import android.util.Log;
import android.view.Surface;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8): a video recorded here made smaller on a device
 * (VideoShrink), from a made-up source, never a camera or a microphone: four coloured quarters drawn into an H.264
 * encoder, a tone into AAC, turned 90 degrees by the flag of the file, as a phone's camera app writes one. Made smaller,
 * it fits the box, keeps its turn, its length, its sound and its picture; one inside the box at its rate stays byte for
 * byte; after a Cancel it is as it was.
 */
@RunWith(AndroidJUnit4.class)
public class VideoShrinkDeviceTest
{
    private static final String TAG = "VideoShrinkDeviceTest";
    private static final int FPS = 30;
    private static final int SAMPLE_RATE = 44_100;
    /** The colours of the quarters, from the top left, clockwise. */
    private static final int[] QUARTERS = {Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW};

    private File dir;

    @Before
    public void setUp()
    {
        final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        dir = new File(context.getCacheDir(), "video-shrink-device-test");
        assertTrue(dir.isDirectory() || dir.mkdirs());
    }

    @After
    public void tearDown()
    {
        final File[] left = dir.listFiles();
        if (left != null)
        {
            for (final File file : left)
            {
                assertTrue(file.delete());
            }
        }
        assertTrue(dir.delete());
    }

    @Test
    public void a_video_over_the_box_is_made_smaller_with_its_turn_its_sound_and_its_picture() throws Exception
    {
        final File video = new File(dir, "VID_1.mp4");
        make(video, 1920, 1080, 90, 3_000L, 12_000);
        final Bitmap before = frame(video);
        final long beforeMs = durationMs(video);
        final long beforeBytes = video.length();

        VideoShrink.fitInPlace(video, CameraQuality.videoBox(CameraQuality.HD, false), CameraQuality.HD_KBPS, null,
                               null);

        assertEquals("the size of the box", 1280, metadata(video, MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
        assertEquals(720, metadata(video, MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
        assertEquals("its turn kept", 90, metadata(video, MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION));
        final long afterMs = durationMs(video);
        Log.i(TAG, "made smaller: " + beforeBytes + " -> " + video.length() + " bytes, " + beforeMs + " -> " + afterMs
                   + " ms");
        assertTrue("its length kept: " + beforeMs + " vs " + afterMs, Math.abs(beforeMs - afterMs) <= 150L);
        assertTrue("its sound kept", hasTrack(video, "audio/"));
        assertFalse("no scratch left", new File(dir, "VID_1.mp4.small").exists());
        // Its picture is the source's, turned the same way: the colour of each quarter in the same place.
        final Bitmap after = frame(video);
        assertEquals("as tall to its width as before", (float) before.getWidth() / before.getHeight(),
                     (float) after.getWidth() / after.getHeight(), 0.02f);
        for (int q = 0; q < 4; q++)
        {
            final int was = centreOfQuarter(before, q);
            final int is = centreOfQuarter(after, q);
            assertTrue("quarter " + q + ": " + Integer.toHexString(was) + " vs " + Integer.toHexString(is),
                       near(was, is));
        }
    }

    @Test
    public void a_video_inside_the_box_at_its_rate_stays_byte_for_byte() throws Exception
    {
        final File video = new File(dir, "VID_2.mp4");
        make(video, 1280, 720, 90, 2_000L, 1_000);
        final byte[] before = Files.readAllBytes(video.toPath());
        VideoShrink.fitInPlace(video, CameraQuality.videoBox(CameraQuality.HD, false), CameraQuality.HD_KBPS, null,
                               null);
        assertArrayEquals(before, Files.readAllBytes(video.toPath()));
    }

    @Test
    public void a_cancel_leaves_the_video_as_it_was() throws Exception
    {
        final File video = new File(dir, "VID_3.mp4");
        make(video, 1920, 1080, 0, 2_000L, 12_000);
        final byte[] before = Files.readAllBytes(video.toPath());
        final OutgoingFilePreparation.Job job = new OutgoingFilePreparation.Job(1L, video.length(), null);
        job.cancel();
        VideoShrink.fitInPlace(video, CameraQuality.videoBox(CameraQuality.HD, false), CameraQuality.HD_KBPS, job,
                               null);
        assertArrayEquals(before, Files.readAllBytes(video.toPath()));
        assertFalse("no scratch left", new File(dir, "VID_3.mp4.small").exists());
    }

    // ---- the made-up source ----

    /** A video of {@code width} by {@code height}, turned {@code rotation}, {@code ms} long at {@code kbps}. */
    private static void make(final File file, final int width, final int height, final int rotation, final long ms,
                             final int kbps) throws Exception
    {
        final MediaFormat format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height);
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        format.setInteger(MediaFormat.KEY_BIT_RATE, kbps * 1000);
        format.setInteger(MediaFormat.KEY_FRAME_RATE, FPS);
        format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
        final MediaCodec video = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
        video.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        final Surface input = video.createInputSurface();
        video.start();
        final MediaFormat soundFormat = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, SAMPLE_RATE, 1);
        soundFormat.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        soundFormat.setInteger(MediaFormat.KEY_BIT_RATE, 64_000);
        final MediaCodec sound = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
        sound.configure(soundFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        sound.start();
        final Mux mux = new Mux();
        mux.muxer = new MediaMuxer(file.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        mux.muxer.setOrientationHint(rotation);
        final CircleGl egl = new CircleGl();
        EGLSurface surface = null;
        try
        {
            egl.init();
            surface = egl.windowSurface(input);
            egl.makeCurrent(surface);
            // Both tracks before the muxer starts: the sound is encoded whole first, kept, and written after.
            mux.tone = tone(sound, ms);
            final int frames = (int) (ms * FPS / 1000L);
            for (int i = 0; i < frames; i++)
            {
                drawQuarters(width, height);
                egl.presentationTime(surface, i * 1_000_000_000L / FPS);
                egl.swap(surface);
                drain(video, mux, false);
            }
            video.signalEndOfInputStream();
            drain(video, mux, true);
            assertTrue("the encoder gave its format", mux.started);
            for (int i = 0; i < mux.tone.samples.length; i++)
            {
                mux.muxer.writeSampleData(mux.audioTrack, ByteBuffer.wrap(mux.tone.samples[i]), mux.tone.infos[i]);
            }
            mux.muxer.stop();
        }
        finally
        {
            egl.makeIdle();
            egl.releaseSurface(surface);
            egl.release();
            input.release();
            video.stop();
            video.release();
            sound.release();
            mux.muxer.release();
        }
    }

    /** The file being written and its tracks. */
    private static final class Mux
    {
        MediaMuxer muxer;
        Encoded tone;
        int videoTrack = -1;
        int audioTrack = -1;
        boolean started;
    }

    /** What the picture encoder has given into the file; to its end when {@code toEnd}, else what is ready. */
    private static void drain(final MediaCodec video, final Mux mux, final boolean toEnd)
    {
        final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        int waits = 0;
        while (true)
        {
            final int index = video.dequeueOutputBuffer(info, toEnd ? 10_000L : 0L);
            if (index == MediaCodec.INFO_TRY_AGAIN_LATER)
            {
                if (!toEnd)
                {
                    return;
                }
                assertTrue("the encoder ends", ++waits < 500);
                continue;
            }
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED)
            {
                mux.videoTrack = mux.muxer.addTrack(video.getOutputFormat());
                mux.audioTrack = mux.muxer.addTrack(mux.tone.format);
                mux.muxer.start();
                mux.started = true;
                continue;
            }
            if (index < 0)
            {
                continue;
            }
            final ByteBuffer data = video.getOutputBuffer(index);
            if (((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) && (info.size > 0) && mux.started
                && (data != null))
            {
                data.position(info.offset);
                data.limit(info.offset + info.size);
                mux.muxer.writeSampleData(mux.videoTrack, data, info);
            }
            video.releaseOutputBuffer(index, false);
            if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0)
            {
                return;
            }
        }
    }

    private static void drawQuarters(final int width, final int height)
    {
        GLES20.glViewport(0, 0, width, height);
        GLES20.glEnable(GLES20.GL_SCISSOR_TEST);
        final int halfWidth = width / 2;
        final int halfHeight = height / 2;
        // GL counts from the bottom left: the top left quarter is at (0, halfHeight).
        final int[][] at = {{0, halfHeight}, {halfWidth, halfHeight}, {halfWidth, 0}, {0, 0}};
        for (int q = 0; q < 4; q++)
        {
            GLES20.glScissor(at[q][0], at[q][1], halfWidth, halfHeight);
            GLES20.glClearColor(Color.red(QUARTERS[q]) / 255f, Color.green(QUARTERS[q]) / 255f,
                                Color.blue(QUARTERS[q]) / 255f, 1f);
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        }
        GLES20.glDisable(GLES20.GL_SCISSOR_TEST);
    }

    /** A sound track encoded whole: its format and its samples. */
    private static final class Encoded
    {
        MediaFormat format;
        byte[][] samples;
        MediaCodec.BufferInfo[] infos;
    }

    /** A 440 Hz tone of {@code ms} through {@code sound}, an AAC encoder already started. */
    private static Encoded tone(final MediaCodec sound, final long ms)
    {
        final int total = (int) (SAMPLE_RATE * ms / 1000L);
        final java.util.List<byte[]> samples = new java.util.ArrayList<>();
        final java.util.List<MediaCodec.BufferInfo> infos = new java.util.ArrayList<>();
        final Encoded out = new Encoded();
        final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        int fed = 0;
        boolean inputDone = false;
        boolean done = false;
        while (!done)
        {
            if (!inputDone)
            {
                final int index = sound.dequeueInputBuffer(10_000L);
                if (index >= 0)
                {
                    final ByteBuffer buffer = sound.getInputBuffer(index);
                    assertNotNull(buffer);
                    buffer.clear();
                    buffer.order(ByteOrder.LITTLE_ENDIAN);
                    final int count = Math.min(buffer.remaining() / 2, Math.min(1024, total - fed));
                    for (int i = 0; i < count; i++)
                    {
                        final double t = (double) (fed + i) / SAMPLE_RATE;
                        buffer.putShort((short) (Math.sin(2.0 * Math.PI * 440.0 * t) * 8_000.0));
                    }
                    final long us = fed * 1_000_000L / SAMPLE_RATE;
                    fed += count;
                    inputDone = fed >= total;
                    sound.queueInputBuffer(index, 0, count * 2, us,
                                           inputDone ? MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0);
                }
            }
            final int index = sound.dequeueOutputBuffer(info, 10_000L);
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED)
            {
                out.format = sound.getOutputFormat();
            }
            else if (index >= 0)
            {
                final ByteBuffer data = sound.getOutputBuffer(index);
                if (((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) && (info.size > 0) && (data != null))
                {
                    final byte[] bytes = new byte[info.size];
                    data.position(info.offset);
                    data.get(bytes);
                    samples.add(bytes);
                    final MediaCodec.BufferInfo kept = new MediaCodec.BufferInfo();
                    kept.set(0, info.size, info.presentationTimeUs, info.flags);
                    infos.add(kept);
                }
                sound.releaseOutputBuffer(index, false);
                done = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
            }
        }
        sound.stop();
        assertNotNull("the sound encoder gave its format", out.format);
        out.samples = samples.toArray(new byte[0][]);
        out.infos = infos.toArray(new MediaCodec.BufferInfo[0]);
        return out;
    }

    // ---- what a file says ----

    private static int metadata(final File file, final int key) throws IOException
    {
        final MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try
        {
            retriever.setDataSource(file.getAbsolutePath());
            final String value = retriever.extractMetadata(key);
            return value == null ? -1 : Integer.parseInt(value);
        }
        finally
        {
            retriever.release();
        }
    }

    private static long durationMs(final File file) throws IOException
    {
        return metadata(file, MediaMetadataRetriever.METADATA_KEY_DURATION);
    }

    /** The picture at one second, as the gallery shows it: turned by the flag of the file. */
    private static Bitmap frame(final File file) throws IOException
    {
        final MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try
        {
            retriever.setDataSource(file.getAbsolutePath());
            final Bitmap frame = retriever.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            assertNotNull("a picture at one second", frame);
            return frame;
        }
        finally
        {
            retriever.release();
        }
    }

    private static boolean hasTrack(final File file, final String prefix) throws IOException
    {
        final MediaExtractor extractor = new MediaExtractor();
        try
        {
            extractor.setDataSource(file.getAbsolutePath());
            return CircleReencode.track(extractor, prefix) >= 0;
        }
        finally
        {
            extractor.release();
        }
    }

    /** The colour at the centre of quarter {@code q} of {@code picture}: 0 top left, 1 top right, 2 and 3 below. */
    private static int centreOfQuarter(final Bitmap picture, final int q)
    {
        final int x = (q == 0 || q == 3) ? picture.getWidth() / 4 : picture.getWidth() * 3 / 4;
        final int y = (q < 2) ? picture.getHeight() / 4 : picture.getHeight() * 3 / 4;
        return picture.getPixel(x, y);
    }

    private static boolean near(final int a, final int b)
    {
        return Math.abs(Color.red(a) - Color.red(b)) <= 40 && Math.abs(Color.green(a) - Color.green(b)) <= 40
               && Math.abs(Color.blue(a) - Color.blue(b)) <= 40;
    }

}
