package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 33, 15.12.2026): the owner's calls between an iPhone and Android, sound going and no picture either
 * way. Answer on an incoming video call answers with sound alone, and Android then dropped every frame of theirs and
 * had no way to start its camera, while iOS shows their video whenever it comes and turns its camera on in the middle
 * of a call. Android now shows their video in any call and has Camera, the switch of our camera, in every answered
 * call. The rules are AirCallStage's (AirCallStageTest); here they are read where a call needs a running call and a
 * camera.
 */
public class CallVideoAnyCallWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";

    private static String read(final String path) throws IOException
    {
        return new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8);
    }

    /** The source from the first occurrence of {@code from} to the first occurrence of {@code to} after it. */
    private static String between(final String source, final String from, final String to)
    {
        final int start = source.indexOf(from);
        assertTrue("missing: " + from, start >= 0);
        final int end = source.indexOf(to, start + from.length());
        assertTrue("missing after " + from + ": " + to, end > start);
        return source.substring(start, end);
    }

    private static int at(final String source, final String what)
    {
        final int index = source.indexOf(what);
        assertTrue("missing: " + what, index >= 0);
        return index;
    }

    @Test
    public void theirFrameIsNotDroppedInACallThatGoesWithSoundAlone() throws IOException
    {
        final String receive = between(read(JAVA + "MainActivity.java"),
                                       "static void android_toxav_callback_video_receive_frame_cb_method(",
                                       "static void ensureVideoRenderThread()");
        assertTrue(receive.contains("AirCallStage.showsTheirFrame("));
        assertTrue("a frame after their stop shows again", receive.contains("Callstate.their_video_on))"));
        assertFalse("their frame is dropped in an audio call again", receive.contains("Callstate.audio_call"));
        // The proximity sensor's flag still has a say, before any work on the frame.
        assertTrue(at(receive, "Callstate.other_video_enabled != 0") < at(receive, "allocate_video_buffer_1("));
    }

    @Test
    public void anAudioCallOfTheirsStartsWithTheScreenTakingTheirVideo() throws IOException
    {
        final String main = read(JAVA + "MainActivity.java");
        assertFalse("an audio call of theirs shuts their video again",
                    main.contains("Callstate.other_video_enabled = f_video_enabled;"));
        final String incoming = between(main, "Callstate.other_audio_enabled = f_audio_enabled;",
                                        "Callstate.call_init_timestamp = System.currentTimeMillis();");
        assertTrue(incoming.contains("Callstate.other_video_enabled = 1;"));
    }

    @Test
    public void theirPictureLeavesTheStageWhenTheyStopTheirVideo() throws IOException
    {
        final String state = between(read(JAVA + "MainActivity.java"),
                                     "static void android_toxav_callback_call_state_cb_method(",
                                     "static void android_toxav_callback_bit_rate_status_cb_method(");
        final int kept = at(state, "Callstate.tox_call_state = a_TOXAV_FRIEND_CALL_STATE;");
        final int goesOn = at(state, "if (AirCallStage.callGoesOn(a_TOXAV_FRIEND_CALL_STATE))");
        final int says = at(state, "final boolean their_video = AirCallStage.theySendVideo(a_TOXAV_FRIEND_CALL_STATE);");
        final int stopped = at(state, "if (!their_video && Callstate.their_video_on)");
        final int cleared = at(state, "CallingActivity.clear_their_picture();");
        final int noted = at(state, "Callstate.their_video_on = their_video;");
        assertTrue(kept < goesOn && goesOn < says && says < stopped && stopped < cleared && cleared < noted);
        // Each call starts with their video taken as on (a call answered with Answer gets no state until they change).
        final String reset = between(read(JAVA + "Callstate.java"), "static void reset_values()", "\n    }\n");
        assertTrue(reset.contains("Callstate.their_video_on = true;"));

        final String activity = read(JAVA + "CallingActivity.java");
        assertTrue(between(activity, "static void clear_their_picture()", "\n    }\n")
                           .contains("mContentView.clearStagePicture()"));
        final String clear = between(read(JAVA + "CustomVideoImageView.java"), "void clearStagePicture()", "\n    }\n");
        assertTrue(clear.contains("hasPicture = false;"));
        assertTrue("the stage is laid out again", clear.contains("post(onStagePicture);"));
    }

    @Test
    public void noVideoRateReachesToxavWithOurCameraOff() throws IOException
    {
        final String helper = read(JAVA + "HelperGeneric.java");
        for (final String method : new String[]{"public static void applyActiveCallVideoBitrate()",
                                                "public static void adaptVideoBitrateFromSuggestion("})
        {
            final String body = between(helper, method, "\n    }\n");
            final int asked = at(body, "if (!AirCallStage.givesVideoRate(!Callstate.audio_call))");
            final int given = at(body, "MainActivity.toxav_bit_rate_set(fn, Callstate.audio_bitrate, Callstate.video_bitrate);");
            assertTrue(method, asked < given);
        }
    }

    @Test
    public void aCallStartsOnceAndItsLaterStatesRestartNothing() throws IOException
    {
        final String state = between(read(JAVA + "MainActivity.java"),
                                     "static void android_toxav_callback_call_state_cb_method(",
                                     "static void android_toxav_callback_bit_rate_status_cb_method(");
        final String start = between(state, "TOXAV_FRIEND_CALL_STATE_ACCEPTING_A.value + TOXAV_FRIEND_CALL_STATE_ACCEPTING_V.value)) > 0)",
                                     "on_call_started_actions();");
        assertTrue("their video turned on or off restarts the timer and the connected tone",
                   start.contains("&& (Callstate.call_start_timestamp <= 0))"));
        assertTrue(start.contains("Callstate.call_start_timestamp = System.currentTimeMillis();"));
    }

    @Test
    public void cameraStandsInTheRowOfEveryAnsweredCall() throws IOException
    {
        final String layout = read(RES + "layout/activity_calling.xml");
        final int column = at(layout, "android:id=\"@+id/air_call_camera_switch_column\"");
        assertTrue(at(layout, "android:id=\"@+id/camera_switch_button\"") > column);
        // Microphone, Speaker, Camera, End, as iOS orders its row; C07 (redesign v2): Flip went to the top bar.
        assertTrue(at(layout, "android:id=\"@+id/air_call_speaker_column\"") < column);
        final int flip = at(layout, "android:id=\"@+id/air_call_camera_column\"");
        assertTrue(at(layout, "android:id=\"@+id/air_call_top_bar\"") < flip);
        assertTrue(flip < at(layout, "android:id=\"@+id/air_call_head_zone\""));
        assertTrue(flip < at(layout, "android:id=\"@+id/bottom\""));

        final String activity = read(JAVA + "CallingActivity.java");
        final String controls = between(activity, "private void apply_call_controls()", "\n    }\n");
        assertTrue(controls.contains("show_control(R.id.air_call_camera_switch_column, camera_switch_button, "
                                     + "AirCallStage.cameraSwitchShown(ringing));"));
        assertTrue(controls.contains("show_camera_switch();"));
        assertTrue(activity.contains("camera_switch_button.setOnClickListener(v -> switch_own_camera());"));
    }

    /**
     * C07 (the kit and iOS: Decline, With video, Answer): With video stands on every incoming call. On a call that came
     * with sound alone it answers as Answer does and then turns our camera on the way Camera does (switch_own_camera:
     * the camera asked for if it was not allowed, refused it says why); on a video call it answers with video as before.
     */
    @Test
    public void withVideoStandsOnEveryIncomingCallAndTurnsOurCameraOn() throws IOException
    {
        final String activity = read(JAVA + "CallingActivity.java");
        final String controls = between(activity, "private void apply_call_controls()", "\n    }\n");
        assertTrue(controls.contains(
                "show_control(R.id.air_call_video_column, findViewById(R.id.air_call_answer_video_button), ringing);"));
        assertTrue(controls.contains("show_control(R.id.air_call_answer_column, accept_button, ringing);"));
        assertTrue(activity.contains("findViewById(R.id.air_call_answer_video_button).setOnClickListener(v -> {"));

        final String answer = between(activity, "private void answer_call(final boolean withVideo)", "\n    }\n");
        assertTrue(answer.contains("answer_with_video = withVideo && !Callstate.audio_call;"));
        assertTrue(answer.contains("camera_after_answer = withVideo && Callstate.audio_call;"));

        final String accept = between(activity, "private void performIncomingCallAcceptance()", "\n    }\n");
        final int answered = at(accept, "Callstate.accepted_call = 1;");
        final int started = at(accept, "on_call_started_actions();");
        final int camera = at(accept, "if (camera_after_answer)");
        assertTrue("the camera after the call is answered and started", answered < started && started < camera);
        assertTrue(accept.substring(camera).contains("camera_after_answer = false;\n            switch_own_camera();"));

        // Its words, in every language of the calls.
        final java.io.File[] folders = new java.io.File(RES).listFiles();
        assertNotNull(folders);
        int languages = 0;
        for (final java.io.File folder : folders)
        {
            final java.io.File strings = new java.io.File(folder, "strings_air_calls.xml");
            if (strings.isFile())
            {
                languages++;
                assertTrue(folder.getName(), read(strings.getPath()).contains("<string name=\"air_call_answer_video\">"));
            }
        }
        assertEquals(37, languages);
    }

    @Test
    public void cameraOnStartsOurPictureInTheMiddleOfACall() throws IOException
    {
        final String activity = read(JAVA + "CallingActivity.java");
        final String press = between(activity, "private void switch_own_camera()", "\n    }\n");
        assertTrue("a video call turns its camera off", press.contains("own_camera_off();"));
        assertTrue("an unallowed camera is asked for", press.contains("pendingCallPermissionAction = this::own_camera_on;"));
        assertTrue(press.contains("HelperCall.requestCallPermissions(this, false);"));

        final String on = between(activity, "private void own_camera_on()", "\n    }\n");
        assertTrue("refused, it says why", on.contains("HelperCall.explainMissingPermission(this, false, null)"));
        assertTrue(on.contains("for (final long rate : AirCallStage.cameraOnRates(Callstate.video_bitrate))"));
        final int rate = at(on, "taken = (fn < 0) ? 0 : toxav_bit_rate_set(fn, -1, rate);");
        assertTrue("the last rate must take", on.contains("if (taken != 1)"));
        final int video = at(on, "Callstate.audio_call = false;");
        final int open = at(on, "scheduleCameraOpen();");
        assertTrue("toxav takes our video before the camera sends it", rate < video && video < open);
        assertTrue(on.contains("apply_call_controls();"));
    }

    @Test
    public void cameraOffStopsOurPictureAndTheCallGoesOnWithSoundAlone() throws IOException
    {
        final String off = between(read(JAVA + "CallingActivity.java"), "private void own_camera_off()", "\n    }\n");
        final int rate = at(off, "toxav_bit_rate_set(fn, -1, 0);");
        final int sound = at(off, "Callstate.audio_call = true;");
        final int letGo = at(off, "CameraWrapper.getInstance().doStopCamera();");
        assertTrue(rate < sound && sound < letGo);
        assertTrue(off.contains("AirCallStage.ownBoxUp(Callstate.audio_call, Callstate.camera_opened, pendingCameraOpen)"));
        assertTrue(off.contains("apply_call_controls();"));
    }

    @Test
    public void theSwitchReadsOnOrOffAsTheMicrophoneDoes() throws IOException
    {
        final String show = between(read(JAVA + "CallingActivity.java"), "private void show_camera_switch()", "\n    }\n");
        assertTrue(show.contains("final boolean on = !Callstate.audio_call;"));
        assertTrue(show.contains("R.drawable.kq_ic_video : R.drawable.air_call_ic_video_off"));
        assertTrue(show.contains("camera_switch_button.setActivated(on);"));
        assertTrue(show.contains("R.string.air_call_camera_on : R.string.air_call_camera_off"));
        final String words = read(RES + "values/strings_air_calls.xml");
        assertTrue(words.contains("<string name=\"air_call_camera\">Camera</string>"));
    }
}
