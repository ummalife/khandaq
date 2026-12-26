package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (CALL-04, task 53; docs/CALL-ON-TOP.md section 9): a video call whose picture went as the person left the
 * app, where other messengers keep it over the other apps. The rule of the call screen's picture in picture on
 * Android: which call goes into it, how it goes in on each version of Android, and Back. CallOnTopWiringTest reads
 * the rule where the call screen uses it.
 */
public class AirCallOnTopTest
{
    /** Callstate.state of a call that rings or is on; 0 is no call. */
    private static final int CALL = 1;
    /** Android 8 and 11. */
    private static final int[] BEFORE_12 = {26, 30};
    /** Android 12 and 16. */
    private static final int[] FROM_12 = {31, 36};

    @Test
    public void a_call_that_rings_or_is_on_goes_into_picture_in_picture_on_a_device_that_has_it()
    {
        assertTrue(AirCallOnTop.pictureInPicture(true, CALL, false, false));
        assertFalse("no call", AirCallOnTop.pictureInPicture(true, 0, false, false));
        assertFalse("a device without picture in picture", AirCallOnTop.pictureInPicture(false, CALL, false, false));
        assertFalse("the screen says why the call could not go on",
                    AirCallOnTop.pictureInPicture(true, CALL, true, false));
        assertFalse("the screen closes", AirCallOnTop.pictureInPicture(true, CALL, false, true));
    }

    @Test
    public void android_12_and_later_take_the_screen_in_themselves_and_android_8_to_11_ask_as_the_person_leaves()
    {
        for (final int sdk : FROM_12)
        {
            assertTrue("taken in on " + sdk, AirCallOnTop.autoEnter(sdk, true, CALL, false, false));
            assertFalse("asked again on " + sdk, AirCallOnTop.enterAsLeaving(sdk, true, CALL, false, false));
        }
        for (final int sdk : BEFORE_12)
        {
            assertFalse("taken in on " + sdk, AirCallOnTop.autoEnter(sdk, true, CALL, false, false));
            assertTrue("asked on " + sdk, AirCallOnTop.enterAsLeaving(sdk, true, CALL, false, false));
        }
    }

    @Test
    public void neither_way_takes_a_call_that_is_over_a_screen_that_closes_or_one_that_says_why_a_call_ended()
    {
        for (final int sdk : new int[]{26, 30, 31, 36})
        {
            neither("no call, on " + sdk, sdk, true, 0, false, false);
            neither("a device without picture in picture, on " + sdk, sdk, false, CALL, false, false);
            neither("the screen says why the call could not go on, on " + sdk, sdk, true, CALL, true, false);
            neither("the screen closes, on " + sdk, sdk, true, CALL, false, true);
        }
    }

    @Test
    public void back_minimises_a_call_that_picture_in_picture_can_take_and_does_nothing_else()
    {
        assertTrue(AirCallOnTop.backMinimises(true, CALL, false, false));
        assertFalse("no call", AirCallOnTop.backMinimises(true, 0, false, false));
        assertFalse("a device without picture in picture", AirCallOnTop.backMinimises(false, CALL, false, false));
        assertFalse("the screen says why the call could not go on",
                    AirCallOnTop.backMinimises(true, CALL, true, false));
        assertFalse("the screen closes", AirCallOnTop.backMinimises(true, CALL, false, true));
    }

    @Test
    public void the_close_of_the_picture_leaves_a_screen_that_is_neither_in_it_nor_started()
    {
        assertTrue(AirCallOnTop.pictureClosed(false, false));
        assertFalse("the picture tapped back into the call screen", AirCallOnTop.pictureClosed(false, true));
        assertFalse("still in the picture, the screen off", AirCallOnTop.pictureClosed(true, false));
        assertFalse("still in the picture", AirCallOnTop.pictureClosed(true, true));
    }

    @Test
    public void our_video_pauses_once_as_the_screen_goes_for_a_camera_of_ours_that_is_on_in_an_answered_call()
    {
        assertTrue(AirCallOnTop.pausesOurVideo(true, true, false));
        assertFalse("a call not answered yet", AirCallOnTop.pausesOurVideo(false, true, false));
        assertFalse("our side goes with sound alone", AirCallOnTop.pausesOurVideo(true, false, false));
        // A second rate of 0 would turn toxav's video capability back on (AirCallStage.givesVideoRate).
        assertFalse("paused already", AirCallOnTop.pausesOurVideo(true, true, true));
    }

    @Test
    public void our_video_goes_on_as_our_camera_opens_again_only_where_the_screen_paused_it()
    {
        assertTrue(AirCallOnTop.resumesOurVideo(true, true));
        assertFalse("not paused", AirCallOnTop.resumesOurVideo(false, true));
        assertFalse("our side goes with sound alone", AirCallOnTop.resumesOurVideo(true, false));
    }

    private static void neither(final String why, final int sdk, final boolean systemCan, final int callState,
                                final boolean explainingEnd, final boolean finishing)
    {
        assertFalse(why, AirCallOnTop.autoEnter(sdk, systemCan, callState, explainingEnd, finishing));
        assertFalse(why, AirCallOnTop.enterAsLeaving(sdk, systemCan, callState, explainingEnd, finishing));
    }
}
