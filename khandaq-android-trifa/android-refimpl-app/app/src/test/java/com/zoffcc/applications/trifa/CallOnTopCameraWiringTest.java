package com.zoffcc.applications.trifa;

import org.junit.Test;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (CALL-04, task 53; docs/CALL-ON-TOP.md section 9.2): our camera as the call screen goes out of sight. The
 * picture in picture closed with its close left our camera on, as the system stops the screen while it is still in
 * the picture and takes it out after; and with the camera stopped, the other side kept our last picture, as toxav
 * still told them we send video. Now both ways out of sight stop the camera and pause our video with one rate of 0,
 * and our video goes on with the rates of the call screen's Camera as the camera opens again; Camera off gives no
 * second rate of 0 to a paused video, as a second could flip toxav's capability on again, and the rates of the
 * settings and of toxav's suggestions wait while our video is paused, as they wait for a camera that is off. The rule
 * is AirCallOnTop's (AirCallOnTopTest).
 */
public class CallOnTopCameraWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private static String activity()
    {
        return read(JAVA + "CallingActivity.java");
    }

    @Test
    public void the_screen_out_of_sight_stops_our_camera_and_pauses_our_video_for_the_other_side()
    {
        assertInOrder(bare(body(activity(), "private void screen_gone()")),
                      "sensor_manager.unregisterListener(this);",
                      "displays.unregisterDisplayListener(displayListener);",
                      "CameraWrapper.getInstance().doStopCamera();", "call_stage.onCameraGone();",
                      "pause_our_video();");
    }

    @Test
    public void the_screen_goes_out_of_sight_as_it_stops_outside_the_picture_and_as_the_picture_is_closed()
    {
        final String source = activity();
        assertInOrder(bare(body(source, "protected void onStop()")), "super.onStop();",
                      "if((Build.VERSION.SDK_INT>=Build.VERSION_CODES.N)&&isInPictureInPictureMode()){return;}",
                      "screen_gone();");
        assertTrue("the picture's close", bare(body(source, "public void onPictureInPictureModeChanged(")).contains(
                "if(AirCallOnTop.pictureClosed(isInPictureInPictureMode,"
                + "getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.STARTED))){screen_gone();}"));
    }

    @Test
    public void our_video_pauses_with_one_rate_of_0_and_goes_on_with_the_rates_of_the_camera_switch()
    {
        final String source = activity();
        // toxav refuses a rate while its call signalling is busy (msi_change_capabilities takes its lock only when
        // free): our video counts as paused only where the rate of 0 took, so Camera off still takes it off otherwise.
        assertInOrder(bare(body(source, "private void pause_our_video()")),
                      "if(!AirCallOnTop.pausesOurVideo(Callstate.accepted_call==1,!Callstate.audio_call,"
                      + "Callstate.our_video_paused)){return;}",
                      "if(toxav_bit_rate_set(fn,-1,0)==1){Callstate.our_video_paused=true;}");
        assertInOrder(bare(body(source, "private void resume_our_video()")),
                      "finalbooleanresumes=AirCallOnTop.resumesOurVideo(Callstate.our_video_paused,"
                      + "!Callstate.audio_call);",
                      "Callstate.our_video_paused=false;", "if(!resumes){return;}",
                      "for(finallongrate:AirCallStage.cameraOnRates(Callstate.video_bitrate)){"
                      + "toxav_bit_rate_set(fn,-1,rate);}");
    }

    @Test
    public void our_video_goes_on_as_our_camera_has_opened_again()
    {
        assertInOrder(bare(body(activity(), "public void cameraHasOpened()")),
                      "Callstate.camera_opened=true;", "resume_our_video();");
    }

    @Test
    public void camera_off_gives_no_second_rate_of_0_to_a_video_that_the_screen_paused()
    {
        // The camera may not open again after the screen paused our video (another app holds it); Camera off then.
        assertInOrder(bare(body(activity(), "private void own_camera_off()")),
                      "if((fn>=0)&&!Callstate.our_video_paused){toxav_bit_rate_set(fn,-1,0);}",
                      "Callstate.our_video_paused=false;", "Callstate.audio_call=true;");
    }

    @Test
    public void the_rates_of_the_settings_and_of_toxav_wait_while_our_video_is_paused()
    {
        // toxav turns its video capability on with a video rate given while the call's rate is 0, as the pause left it:
        // a rate of the settings or of toxav's own suggestion then would undo the pause. It is kept for the camera.
        final String helper = read(JAVA + "HelperGeneric.java");
        for (final String method : new String[]{"public static void applyActiveCallVideoBitrate()",
                                                "public static void adaptVideoBitrateFromSuggestion("})
        {
            assertInOrder(bare(body(helper, method)),
                          "if(!AirCallStage.givesVideoRate(!Callstate.audio_call)){return;}",
                          "if(Callstate.our_video_paused){return;}",
                          "MainActivity.toxav_bit_rate_set(fn,Callstate.audio_bitrate,Callstate.video_bitrate);");
        }
    }

    @Test
    public void a_pause_of_our_video_ends_with_its_call()
    {
        assertTrue(bare(body(read(JAVA + "Callstate.java"), "static void reset_values()")).contains(
                "Callstate.our_video_paused=false;"));
    }
}
