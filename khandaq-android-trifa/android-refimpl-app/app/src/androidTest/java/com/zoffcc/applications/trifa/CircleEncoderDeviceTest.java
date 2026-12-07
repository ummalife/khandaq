package com.zoffcc.applications.trifa;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.SurfaceTexture;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.util.Log;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.security.SecureRandom;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 26): the recorder's encoding path on a device (docs/VIDEO-MESSAGES.md sections 2 and 9), fed by the
 * made-up source of debug builds (CircleTestSource: generated frames into the SurfaceTexture the camera would fill, and
 * a generated tone), never by a camera or a microphone. A circle it writes is H.264 and AAC-LC in MP4, square at 480,
 * upright and not mirrored, without a turn left in a flag or a place, at most the cap, its tag's length within 100 ms of
 * the file's own and its side the file's; an encode made once more at the retry bit rate stays all of that.
 */
@RunWith(AndroidJUnit4.class)
public class CircleEncoderDeviceTest
{
    private static final String TAG = "CircleEncoderDeviceTest";

    private static Context context()
    {
        return InstrumentationRegistry.getInstrumentation().getTargetContext();
    }

    /** A circle of about {@code ms} from the made-up source, finished as the recorder finishes one. */
    private static CircleRecorder.Made record(final long ms) throws Exception
    {
        final Context c = context();
        final File dir = new File(c.getCacheDir(), "circle-device-test");
        assertTrue(dir.isDirectory() || dir.mkdirs());
        final File file = new File(dir, VideoMessages.newFileName(new SecureRandom()));
        final CircleTestSource source = new CircleTestSource(c);
        final CircleEncoder encoder = new CircleEncoder(file, VideoMessages.VIDEO_KBPS, source.sound());
        encoder.start();
        final CountDownLatch first = new CountDownLatch(1);
        source.open(new CircleSource.Sink()
        {
            @Override
            public SurfaceTexture input(final int width, final int height, final int rotationDegrees)
            {
                first.countDown();
                return encoder.newInput(width, height, rotationDegrees);
            }

            @Override
            public void rotation(final int width, final int height, final int rotationDegrees)
            {
                encoder.setRotation(width, height, rotationDegrees);
            }

            @Override
            public void mirrored(final boolean mirrored)
            {
            }

            @Override
            public void failed()
            {
            }
        });
        assertTrue("the source asked for its input", first.await(5, TimeUnit.SECONDS));
        final long until = System.currentTimeMillis() + ms + 5_000L;
        while (encoder.elapsedMs() < ms && System.currentTimeMillis() < until)
        {
            Thread.sleep(20L);
        }
        assertTrue("pictures came", encoder.hasPicture());
        source.close();
        return CircleRecorder.finish(encoder, new SecureRandom());
    }

    @Test
    public void a_circle_is_h264_and_aac_in_mp4_square_at_480_within_the_cap() throws Exception
    {
        final CircleRecorder.Made made = record(3_000L);
        assertNotNull("a circle was made", made);
        try
        {
            checkFile(made.file);
            assertTrue(made.name.matches("circle_[0-9a-f]{8}\\.mp4"));
            final VideoMessages.Tag tag = VideoMessages.readTag(made.tagHex);
            assertNotNull("its id is a tag", tag);
            assertEquals(VideoMessages.SIDE_PX, tag.side);
            final long own = CircleRecorder.measuredMs(made.file);
            Log.i(TAG, "made: tag " + tag.durationMs + " ms, file " + own + " ms, " + made.file.length() + " bytes");
            assertTrue("the tag's length is the file's, within 100 ms: " + tag.durationMs + " vs " + own,
                       Math.abs(tag.durationMs - own) <= 100L);
            assertTrue("about the length asked for: " + own, own >= 2_700L && own <= 4_000L);
            assertTrue(made.file.length() <= VideoMessages.CAP_BYTES);
            assertTrue("about the budget of the target bit rate",
                       made.file.length() <= VideoMessages.budgetBytes(own, VideoMessages.VIDEO_MAX_KBPS,
                                                                       VideoMessages.AUDIO_KBPS) * 2);
            assertTrue("upright and not mirrored", upright(made.file));
            // The kind every client gives it: a circle, by its name, its size and its tag.
            assertTrue(VideoMessages.isCircle(made.name, made.file.length(), made.tagHex));
        }
        finally
        {
            assertTrue(made.file.delete());
        }
    }

    @Test
    public void an_encode_made_again_at_the_retry_bit_rate_is_still_a_circle() throws Exception
    {
        final CircleRecorder.Made made = record(2_000L);
        assertNotNull(made);
        final File again = new File(made.file.getParentFile(), "again_" + made.name);
        try
        {
            assertTrue("made again", CircleReencode.run(made.file, again, VideoMessages.RETRY_VIDEO_KBPS));
            checkFile(again);
            assertTrue("upright and not mirrored", upright(again));
            final long before = CircleRecorder.measuredMs(made.file);
            final long after = CircleRecorder.measuredMs(again);
            Log.i(TAG, "again: " + made.file.length() + " -> " + again.length() + " bytes, " + before + " -> "
                       + after + " ms");
            assertTrue("its length stays: " + before + " vs " + after, Math.abs(before - after) <= 150L);
        }
        finally
        {
            made.file.delete();
            again.delete();
        }
    }

    @Test
    public void the_cap_keeps_retries_and_gives_up_as_the_contract_says()
    {
        assertEquals(CircleRecorder.CapStep.KEEP, CircleRecorder.capStep(VideoMessages.CAP_BYTES, false));
        assertEquals(CircleRecorder.CapStep.RETRY, CircleRecorder.capStep(VideoMessages.CAP_BYTES + 1, false));
        assertEquals(CircleRecorder.CapStep.FAIL, CircleRecorder.capStep(VideoMessages.CAP_BYTES + 1, true));
    }

    /** H.264 square at 480 with no turn in a flag, AAC-LC in one channel, MP4, and no place written. */
    private static void checkFile(final File file) throws Exception
    {
        final MediaExtractor extractor = new MediaExtractor();
        try
        {
            extractor.setDataSource(file.getAbsolutePath());
            assertEquals("a picture and a sound", 2, extractor.getTrackCount());
            boolean video = false;
            boolean audio = false;
            for (int i = 0; i < extractor.getTrackCount(); i++)
            {
                final MediaFormat f = extractor.getTrackFormat(i);
                final String mime = f.getString(MediaFormat.KEY_MIME);
                if (MediaFormat.MIMETYPE_VIDEO_AVC.equals(mime))
                {
                    video = true;
                    assertEquals(VideoMessages.SIDE_PX, f.getInteger(MediaFormat.KEY_WIDTH));
                    assertEquals(VideoMessages.SIDE_PX, f.getInteger(MediaFormat.KEY_HEIGHT));
                    if (f.containsKey(MediaFormat.KEY_ROTATION))
                    {
                        assertEquals("the turn is in the pixels", 0, f.getInteger(MediaFormat.KEY_ROTATION));
                    }
                }
                else if (MediaFormat.MIMETYPE_AUDIO_AAC.equals(mime))
                {
                    audio = true;
                    assertEquals(1, f.getInteger(MediaFormat.KEY_CHANNEL_COUNT));
                    final int rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    assertTrue("48 or 44.1 kHz: " + rate, rate == 48000 || rate == 44100);
                }
            }
            assertTrue("H.264", video);
            assertTrue("AAC", audio);
        }
        finally
        {
            extractor.release();
        }
        final MediaMetadataRetriever r = new MediaMetadataRetriever();
        try
        {
            r.setDataSource(file.getAbsolutePath());
            assertEquals("video/mp4", r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE));
            assertNull("no place", r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION));
            final String turn = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION);
            assertTrue("no turn in a flag: " + turn, turn == null || "0".equals(turn));
        }
        finally
        {
            r.release();
        }
    }

    /**
     * Its first picture shows the made-up source's quarters where they stand upright: red at the top left, green at
     * the top right, blue at the bottom left, yellow at the bottom right. A missing turn or a mirror moves them.
     */
    private static boolean upright(final File file) throws Exception
    {
        final MediaMetadataRetriever r = new MediaMetadataRetriever();
        try
        {
            r.setDataSource(file.getAbsolutePath());
            final Bitmap frame = r.getFrameAtTime(500_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            assertNotNull(frame);
            final int w = frame.getWidth();
            final int h = frame.getHeight();
            final int[][] at = {{w / 8, h / 8}, {w * 7 / 8, h / 8}, {w / 8, h * 7 / 8}, {w * 7 / 8, h * 7 / 8}};
            for (int i = 0; i < at.length; i++)
            {
                final int seen = frame.getPixel(at[i][0], at[i][1]);
                final int wanted = CircleTestSource.QUARTERS[i];
                Log.i(TAG, "quarter " + i + ": " + Integer.toHexString(seen));
                if (!near(seen, wanted))
                {
                    return false;
                }
            }
            return true;
        }
        finally
        {
            r.release();
        }
    }

    private static boolean near(final int seen, final int wanted)
    {
        return Math.abs(Color.red(seen) - Color.red(wanted)) < 80
               && Math.abs(Color.green(seen) - Color.green(wanted)) < 80
               && Math.abs(Color.blue(seen) - Color.blue(wanted)) < 80;
    }
}
