package com.zoffcc.applications.trifa;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static com.zoffcc.applications.trifa.SettingsParitySource.body;
import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8): a video the camera recorded for a chat here goes fitted
 * into the box of Camera quality, 1280 by 720 for HD and 1920 by 1080 for Full HD either way it stands, at that
 * quality's rate (2000 or 4000 kbit/s), its sound and its turn kept. One inside the box goes as it is unless its rate
 * is over the quality's by more than a quarter. A video picked from the gallery goes as it is. The encode itself
 * needs the phone's codecs (VideoShrinkDeviceTest); here the rules, and the copy that gives the shrink its bar and
 * Cancel.
 */
public class VideoShrinkTest
{
    private static final int[] HD = {1280, 720};
    private static final int[] FULL_HD = {1920, 1080};

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void only_a_video_the_camera_recorded_for_a_chat_is_made_again()
    {
        final String here = "content://" + KhandaqProviders.STD_FILE_PROVIDER + "/tmpdir/";
        assertTrue(VideoShrink.recordedHere(here + "VID_1735400000000.mp4"));
        assertFalse(VideoShrink.recordedHere(here + "IMG_1735400000000.jpg"));
        assertFalse(VideoShrink.recordedHere(here + "VID_1735400000000.mov"));
        assertFalse(VideoShrink.recordedHere(here + "VID_.mp4"));
        assertFalse(VideoShrink.recordedHere(here + "clip.mp4"));
        assertFalse(VideoShrink.recordedHere(here + "sub/VID_1.mp4"));
        assertFalse(VideoShrink.recordedHere("content://media/external/video/media/12"));
        assertFalse(VideoShrink.recordedHere("content://com.example.files/tmpdir/VID_1.mp4"));
        assertFalse(VideoShrink.recordedHere("/storage/emulated/0/DCIM/Camera/VID_1.mp4"));
        assertFalse(VideoShrink.recordedHere(null));
        // The name is the one the camera of a chat and of a group writes.
        for (final String screen : new String[]{"MessageListActivity.java", "GroupMessageListActivity.java"})
        {
            final String code = java(screen);
            assertTrue(screen, code.contains("new java.io.File(getExternalFilesDir(null), \"tmpdir\")"));
            assertTrue(screen, code.contains("final String name = (video ? \"VID_\" : \"IMG_\") "
                                             + "+ System.currentTimeMillis() + (video ? \".mp4\" : \".jpg\");"));
            assertTrue(screen, code.contains("FileProvider.getUriForFile( this, KhandaqProviders.STD_FILE_PROVIDER, "
                                             + "outFile);"));
        }
    }

    @Test
    public void a_video_is_fitted_into_the_box_either_way_it_stands()
    {
        assertArrayEquals(new int[]{1280, 720}, VideoShrink.fit(3840, 2160, HD));
        assertArrayEquals(new int[]{1280, 720}, VideoShrink.fit(1920, 1080, HD));
        assertArrayEquals(new int[]{720, 1280}, VideoShrink.fit(1080, 1920, HD));
        assertArrayEquals(new int[]{1920, 1080}, VideoShrink.fit(3840, 2160, FULL_HD));
        assertArrayEquals(new int[]{1080, 1920}, VideoShrink.fit(2160, 3840, FULL_HD));
        assertArrayEquals(new int[]{960, 720}, VideoShrink.fit(1440, 1080, HD));
        // Its proportions kept, each side even.
        assertArrayEquals(new int[]{1280, 590}, VideoShrink.fit(2340, 1080, HD));
        // Inside the box it keeps its size.
        assertArrayEquals(new int[]{1920, 1080}, VideoShrink.fit(1920, 1080, FULL_HD));
        assertArrayEquals(new int[]{640, 360}, VideoShrink.fit(640, 360, HD));
    }

    @Test
    public void a_video_inside_the_box_goes_as_it_is_unless_its_rate_is_too_high()
    {
        // Over the box.
        assertTrue(VideoShrink.needed(1920, 1080, 10_000L, 1_000_000L, HD, 2000));
        assertTrue(VideoShrink.needed(3840, 2160, 10_000L, 1_000_000L, FULL_HD, 4000));
        // Inside it: 10 s at 4000 kbit/s is 5 MB, up to 5000 kbit/s goes as it is.
        assertFalse(VideoShrink.needed(1920, 1080, 10_000L, 5_000_000L, FULL_HD, 4000));
        assertFalse(VideoShrink.needed(1920, 1080, 10_000L, 6_250_000L, FULL_HD, 4000));
        assertTrue(VideoShrink.needed(1920, 1080, 10_000L, 6_251_000L, FULL_HD, 4000));
        assertTrue("as the phone's camera writes Full HD", VideoShrink.needed(1920, 1080, 10_000L, 21_250_000L,
                                                                                FULL_HD, 4000));
        assertFalse(VideoShrink.needed(1280, 720, 10_000L, 3_000_000L, HD, 2000));
        assertTrue(VideoShrink.needed(1280, 720, 10_000L, 3_200_000L, HD, 2000));
        // What cannot be read goes as it is.
        assertFalse(VideoShrink.needed(0, 0, 10_000L, 100_000_000L, HD, 2000));
        assertFalse(VideoShrink.needed(1280, 720, 0L, 100_000_000L, HD, 2000));
        assertEquals(25, VideoShrink.RATE_MARGIN_PERCENT);
    }

    @Test
    public void a_finish_that_takes_long_is_given_the_copy_and_its_progress() throws IOException
    {
        final File dir = folder.newFolder("outgoing");
        final File copy = new File(dir, "VID_1.mp4");
        assertTrue(copy.createNewFile());
        final File part = OutgoingFilePreparation.partFileFor(copy, 7L);
        final OutgoingFilePreparation.Job job = new OutgoingFilePreparation.Job(7L, 4L, null);
        final List<Long> told = new ArrayList<>();
        final List<Object> given = new ArrayList<>();
        final OutgoingFilePreparation.Finish finish = new OutgoingFilePreparation.Finish()
        {
            @Override
            public OutgoingFilePreparation.Finished apply(final File p)
            {
                given.add("without the copy");
                return OutgoingFilePreparation.Finished.asItIs();
            }

            // No @Override: before task 55 the interface had no such method.
            public OutgoingFilePreparation.Finished apply(final File p, final OutgoingFilePreparation.Job j,
                                                          final OutgoingFilePreparation.ProgressListener progress)
            {
                given.add(j);
                j.setCopiedBytes(2L);
                progress.copied(2L);
                return OutgoingFilePreparation.Finished.asItIs();
            }
        };
        final OutgoingFilePreparation.Result result = OutgoingFilePreparation.copy(
                new ByteArrayInputStream(new byte[]{1, 2, 3, 4}), part, copy, 100L, job, told::add, finish);
        assertEquals(OutgoingFilePreparation.Outcome.DONE, result.outcome);
        assertEquals(Collections.<Object>singletonList(job), given);
        assertEquals(Arrays.asList(4L, 2L), told);
        assertEquals(2L, job.copiedBytes());
    }

    @Test
    public void the_send_fits_a_video_recorded_here_before_it_is_cleaned()
    {
        final String media = java("OutgoingMedia.java");
        final String finish = body(media, "static OutgoingFilePreparation.Finish finish(");
        assertTrue(finish.contains("if (!keepName && VideoShrink.recordedHere(address))"));
        assertTrue(finish.contains("final boolean fullHd = CameraQuality.fullHdAvailable(context);"));
        assertTrue(finish.contains("final int[] box = CameraQuality.videoBox(MainActivity.PREF__video_cam_resolution, "
                                   + "fullHd);"));
        assertTrue(finish.contains("final int kbps = "
                                   + "CameraQuality.ceilingKbps(MainActivity.PREF__video_cam_resolution, fullHd);"));
        assertTrue(finish.contains("VideoShrink.fitInPlace(part, box, kbps, job, progress); "
                                   + "return prepare(part, hintOf(context, address, name), false);"));
        // The copy hands the finish its job and its progress: the bar follows the shrink, and Cancel stops it.
        final String copy = body(java("OutgoingFilePreparation.java"),
                                 "static Result copy(final InputStream in, final File part, final File copy, "
                                 + "final long limitBytes, final Job job, final ProgressListener progress, "
                                 + "final Finish finish)");
        assertTrue(copy.contains("finish.apply(part, job, progress)"));
        final String shrink = java("VideoShrink.java");
        assertTrue(shrink.contains("if ((job != null) && job.isCancelled())"));
        assertTrue(shrink.contains("muxer.setOrientationHint(facts.rotation);"));
    }
}
