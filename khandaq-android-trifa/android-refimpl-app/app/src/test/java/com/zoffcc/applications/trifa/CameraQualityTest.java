package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8): Settings > Calls > Camera quality, HD by default or Full
 * HD, and what each means on Android: the size the camera of a call opens at, the most a call's video climbs to, and
 * the box a video recorded here is fitted into. Full HD where the camera of calls cannot give 1920 by 1080 is HD.
 */
public class CameraQualityTest
{
    private static List<int[]> sizes(final int... pairs)
    {
        final int[][] all = new int[pairs.length / 2][];
        for (int i = 0; i < all.length; i++)
        {
            all[i] = new int[]{pairs[2 * i], pairs[2 * i + 1]};
        }
        return Arrays.asList(all);
    }

    @Test
    public void a_kept_value_reads_as_hd_unless_it_is_full_hd()
    {
        assertEquals(1, CameraQuality.HD);
        assertEquals(2, CameraQuality.FULL_HD);
        assertEquals(CameraQuality.HD, CameraQuality.choice("1"));
        assertEquals(CameraQuality.FULL_HD, CameraQuality.choice("2"));
        // Standard (640 by 480) is gone: a kept one is HD.
        assertEquals(CameraQuality.HD, CameraQuality.choice("0"));
        assertEquals(CameraQuality.HD, CameraQuality.choice(null));
        assertEquals(CameraQuality.HD, CameraQuality.choice("x"));
        assertEquals(CameraQuality.HD, CameraQuality.choice("3"));
    }

    @Test
    public void full_hd_the_camera_cannot_give_is_hd()
    {
        assertEquals(CameraQuality.FULL_HD, CameraQuality.effective(CameraQuality.FULL_HD, true));
        assertEquals(CameraQuality.HD, CameraQuality.effective(CameraQuality.FULL_HD, false));
        assertEquals(CameraQuality.HD, CameraQuality.effective(CameraQuality.HD, true));
        assertEquals(CameraQuality.HD, CameraQuality.effective(CameraQuality.HD, false));
        assertFalse("no phone to ask", CameraQuality.fullHdAvailable(null));
    }

    @Test
    public void the_camera_opens_at_the_size_chosen_or_the_next_below_it_that_it_has()
    {
        final List<int[]> all = sizes(1920, 1080, 1280, 720, 640, 480, 320, 240);
        assertArrayEquals(new int[]{1920, 1080}, CameraQuality.previewSize(CameraQuality.FULL_HD, all));
        assertArrayEquals(new int[]{1280, 720}, CameraQuality.previewSize(CameraQuality.HD, all));
        final List<int[]> noFullHd = sizes(1280, 720, 640, 480);
        assertArrayEquals(new int[]{1280, 720}, CameraQuality.previewSize(CameraQuality.FULL_HD, noFullHd));
        final List<int[]> small = sizes(800, 600, 640, 480);
        assertArrayEquals(new int[]{640, 480}, CameraQuality.previewSize(CameraQuality.FULL_HD, small));
        assertArrayEquals(new int[]{640, 480}, CameraQuality.previewSize(CameraQuality.HD, small));
        // A camera that lists none of them, or nothing, is asked for the size chosen, as before.
        assertArrayEquals(new int[]{1280, 720}, CameraQuality.previewSize(CameraQuality.HD, sizes(800, 600)));
        assertArrayEquals(new int[]{1920, 1080}, CameraQuality.previewSize(CameraQuality.FULL_HD, null));
        assertArrayEquals(new int[]{1280, 720},
                          CameraQuality.previewSize(CameraQuality.HD, Collections.<int[]>emptyList()));
    }

    @Test
    public void full_hd_is_a_camera_that_lists_1920_by_1080()
    {
        assertTrue(CameraQuality.holdsFullHd(sizes(4000, 3000, 1920, 1080, 1280, 720)));
        assertFalse(CameraQuality.holdsFullHd(sizes(1920, 1440, 1440, 1080, 1280, 720)));
        assertFalse(CameraQuality.holdsFullHd(sizes(1080, 1920)));
        assertFalse(CameraQuality.holdsFullHd(null));
    }

    @Test
    public void a_call_climbs_to_2000_for_hd_and_4000_for_full_hd()
    {
        assertEquals(2000, CameraQuality.HD_KBPS);
        assertEquals(4000, CameraQuality.FULL_HD_KBPS);
        assertEquals(2000, CameraQuality.ceilingKbps(CameraQuality.HD, true));
        assertEquals(4000, CameraQuality.ceilingKbps(CameraQuality.FULL_HD, true));
        assertEquals(2000, CameraQuality.ceilingKbps(CameraQuality.FULL_HD, false));
        // The mobile ceilings stay under both.
        assertTrue(TRIFAGlobals.VIDEO_BITRATE_CELLULAR_CEILING < CameraQuality.HD_KBPS);
        assertTrue(TRIFAGlobals.VIDEO_BITRATE_WIFI_CEILING > CameraQuality.FULL_HD_KBPS);
    }

    @Test
    public void a_video_recorded_here_fits_the_box_of_its_quality()
    {
        assertArrayEquals(new int[]{1280, 720}, CameraQuality.videoBox(CameraQuality.HD, true));
        assertArrayEquals(new int[]{1920, 1080}, CameraQuality.videoBox(CameraQuality.FULL_HD, true));
        assertArrayEquals(new int[]{1280, 720}, CameraQuality.videoBox(CameraQuality.FULL_HD, false));
    }
}
