package com.zoffcc.applications.trifa;

import android.Manifest;
import android.app.Application;
import android.content.Context;
import android.content.res.Resources;
import android.graphics.SurfaceTexture;
import android.hardware.Camera;
import android.os.Looper;
import android.os.SystemClock;

import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowCamera;
import org.robolectric.shadows.ShadowPausedAsyncTask;
import org.robolectric.shadows.ShadowToast;
import org.robolectric.util.ReflectionHelpers;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (task 58, 01.01.2027): Flip in a video call turns to the other camera and back as often as it is pressed,
 * and the call goes on with a picture after each: the camera shows in your own box (its preview runs, the one before is
 * let go) and its frames go to the other side upright at its own size. The cameras are Robolectric's: the back one 0,
 * mounted at 90 and with 1280 by 720, the front one 1, mounted at 270 and with 640 by 480 at most, unless a test says
 * otherwise; a test can have one refuse to open or refuse its parameters, as a camera held elsewhere or its driver
 * does. The screen coming back asks for the camera twice (onStart, onResume) and keeps the camera that shows. A Flip
 * that could not turn says so briefly in the words the chat has for no camera; Flip stands only with a camera on each
 * side.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class,
        shadows = {CallCameraFlipTest.Cameras.class, CallCameraFlipTest.Native.class})
public class CallCameraFlipTest
{
    private static final int BACK = 0;
    private static final int FRONT = 1;
    /** A frame of the back camera, 1280 by 720 in YUV 4:2:0. */
    private static final int BACK_BYTES = 1280 * 720 * 3 / 2;

    /** Robolectric's camera, which a test can have refuse to open or to take its parameters. */
    @Implements(Camera.class)
    public static class Cameras extends ShadowCamera
    {
        static final Set<Integer> refused = new HashSet<>();
        static final Set<Integer> refusing_parameters = new HashSet<>();
        int camera_id = -1;
        int display_orientation = 0;

        @Implementation
        protected static Camera open(final int cameraId)
        {
            if (refused.contains(cameraId))
            {
                throw new RuntimeException("Fail to connect to camera service");
            }
            final Camera camera = ShadowCamera.open(cameraId);
            ((Cameras) Shadow.extract(camera)).camera_id = cameraId;
            return camera;
        }

        /** As the platform's: the first back camera, null without one. */
        @Implementation
        protected static Camera open()
        {
            final Camera.CameraInfo info = new Camera.CameraInfo();
            for (int i = 0; i < Camera.getNumberOfCameras(); i++)
            {
                Camera.getCameraInfo(i, info);
                if (info.facing == Camera.CameraInfo.CAMERA_FACING_BACK)
                {
                    return Camera.open(i);
                }
            }
            return null;
        }

        @Override
        @Implementation
        protected void setParameters(final Camera.Parameters parameters)
        {
            if (refusing_parameters.contains(camera_id))
            {
                throw new RuntimeException("setParameters failed");
            }
            super.setParameters(parameters);
        }

        /**
         * As the platform's: the preview turns, the camera's mounting stays. Robolectric's own writes the turn into the
         * camera's CameraInfo.orientation, so the next open of that camera would read its mounting wrong.
         */
        @Override
        @Implementation
        protected void setDisplayOrientation(final int degrees)
        {
            display_orientation = degrees;
        }
    }

    /**
     * toxav's side of a frame: its size and its first byte as it goes out, read from the buffer handed to the native
     * side last (set_JNI_video_buffer2), as the native send does.
     */
    @Implements(value = MainActivity.class, isInAndroidSdk = false)
    public static class Native
    {
        static final List<String> sent = new ArrayList<>();
        static ByteBuffer handed = null;

        @Implementation
        protected static void set_JNI_video_buffer2(final ByteBuffer buffer2, final int frame_width_px,
                                                    final int frame_height_px)
        {
            handed = buffer2;
        }

        @Implementation
        protected static int toxav_video_send_frame_uv_reversed(final long friendnum, final int frame_width_px,
                                                                final int frame_height_px)
        {
            sent.add(frame_width_px + "x" + frame_height_px + ":" + handed.get(0));
            return 0;
        }

        @Implementation
        protected static long tox_friend_by_public_key(final String friend_public_key_string)
        {
            return 0L;
        }
    }

    @Rule
    public final Screens screens = new Screens();

    private CallingActivity activity;
    /** The work of the frames (proccesImageOnBackground), run when a test says. */
    private final List<Runnable> tasks = new ArrayList<>();

    @Before
    public void setUp()
    {
        ShadowCamera.clearCameraInfo();
        Cameras.refused.clear();
        Cameras.refusing_parameters.clear();
        Native.sent.clear();
        Native.handed = null;
        AppLockHelper.markProcessUnlocked();
        ToastGate.HELD.clear();
        ToastGate.lockScreens = 0;
        ShadowToast.reset();
        addCamera(BACK, Camera.CameraInfo.CAMERA_FACING_BACK, 90);
        addCamera(FRONT, Camera.CameraInfo.CAMERA_FACING_FRONT, 270);
        previewSizes(BACK, "1280x720,640x480,320x240");

        final Application app = ApplicationProvider.getApplicationContext();
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO);
        clearCameraState();
        MainActivity.PREF__video_cam_resolution = CameraQuality.HD;
        MainActivity.PREF__camera_get_preview_format = "YV12";
        MainActivity.PREF__use_H264_hw_encoding = false;
        MainActivity.PREF__UV_reversed = true;
        MainActivity.PREF__fps_half = false;
        MainActivity.cache_pubkey_fnum.clear();
        Callstate.audio_call = false;
        Callstate.accepted_call = 1;
        Callstate.our_video_paused = false;
        Callstate.my_video_enabled = 1;
        Callstate.tox_call_state = ToxVars.TOXAV_FRIEND_CALL_STATE.TOXAV_FRIEND_CALL_STATE_SENDING_V.value;
        Callstate.friend_pubkey = "A1B2C3D4E5F60718293A4B5C6D7E8F90A1B2C3D4E5F60718293A4B5C6D7E8F90";
        Callstate.video_bitrate = TRIFAGlobals.GLOBAL_VIDEO_BITRATE;
        Callstate.video_out_codec = TRIFAGlobals.VIDEO_CODEC_VP8;
        Callstate.video_ladder.reset();
        CallingActivity.device_orientation = 0;
        CallingActivity.pendingCameraOpen = false;
        CallingActivity.active_camera_type = CallingActivity.FRONT_CAMERA_USED;

        activity = screens.build(WordsCallingActivity.class).get();
        CallingActivity.ca = activity;
        final SurfaceTexture texture = new SurfaceTexture(0);
        CallingActivity.cameraSurfacePreview = new CameraSurfacePreview(activity, null)
        {
            @Override
            public SurfaceTexture getPreviewTexture()
            {
                return texture;
            }
        };
        ShadowPausedAsyncTask.overrideExecutor(tasks::add);
    }

    @After
    public void tearDown()
    {
        ShadowPausedAsyncTask.overrideExecutor(null);
        CallingActivity.ca = null;
        CallingActivity.cameraSurfacePreview = null;
        CallingActivity.pendingCameraOpen = false;
        CallingActivity.active_camera_type = CallingActivity.FRONT_CAMERA_USED;
        clearCameraState();
        MainActivity.cache_pubkey_fnum.clear();
        Callstate.accepted_call = 0;
        Callstate.tox_call_state = ToxVars.TOXAV_FRIEND_CALL_STATE.TOXAV_FRIEND_CALL_STATE_NONE.value;
        Callstate.friend_pubkey = "-1";
        Callstate.video_ladder.reset();
    }

    private static void clearCameraState()
    {
        ReflectionHelpers.setStaticField(CameraWrapper.class, "mCameraWrapper", null);
        CameraWrapper.mCamera = null;
        CameraWrapper.cameraInfo = null;
        CameraWrapper.camera_preview_size2 = null;
        CameraWrapper.data_new = null;
        CameraWrapper.data_small = null;
        CameraWrapper.camera_video_rotate_angle = 0;
        MainActivity.video_buffer_2 = null;
    }

    private static void addCamera(final int id, final int facing, final int orientation)
    {
        final Camera.CameraInfo info = new Camera.CameraInfo();
        info.facing = facing;
        info.orientation = orientation;
        ShadowCamera.addCameraInfo(id, info);
    }

    /** The preview sizes camera {@code id} lists; Robolectric's camera keeps its parameters for the next open. */
    private static void previewSizes(final int id, final String sizes)
    {
        final Camera camera = Camera.open(id);
        final Camera.Parameters parameters = camera.getParameters();
        parameters.set("preview-size-values", sizes);
        camera.setParameters(parameters);
        camera.release();
    }

    /** The call screen asks for the call's camera, as the answer, onStart and onResume do. */
    private void cameraAsked()
    {
        ReflectionHelpers.callInstanceMethod(activity, "scheduleCameraOpen");
    }

    private static Camera held()
    {
        return CameraWrapper.mCamera;
    }

    private static Cameras shadow(final Camera camera)
    {
        return (Cameras) Shadow.extract(camera);
    }

    /** Camera {@code id} is the call's: it shows, the frames turn by it and Flip knows which one it is. */
    private static void assertShows(final String when, final int id, final boolean front, final Camera camera)
    {
        assertNotNull(when + ": a camera is held", camera);
        assertEquals(when + ": the camera held", id, shadow(camera).camera_id);
        assertTrue(when + ": its preview runs", shadow(camera).isPreviewing());
        assertFalse(when + ": it is not let go", shadow(camera).isReleased());
        assertEquals(when + ": the call knows how it faces",
                     front ? Camera.CameraInfo.CAMERA_FACING_FRONT : Camera.CameraInfo.CAMERA_FACING_BACK,
                     CameraWrapper.cameraInfo.facing);
        assertEquals(when + ": the frames turn upright by it", front ? 270 : 90,
                     CameraWrapper.camera_video_rotate_angle);
        assertEquals(when + ": Flip knows it",
                     front ? CallingActivity.FRONT_CAMERA_USED : CallingActivity.BACK_CAMERA_USED,
                     CallingActivity.active_camera_type);
    }

    /**
     * CameraWrapper.cameraEachSide, called by its name: against a CameraWrapper without it this class still compiles
     * and only the test that asks it fails.
     */
    private static boolean cameraEachSide()
    {
        return ReflectionHelpers.callStaticMethod(CameraWrapper.class, "cameraEachSide");
    }

    /** How many times a Flip said it could not turn (the chat's words for no camera), as a toast. */
    private static int saidNoCamera()
    {
        if (ShadowToast.shownToastCount() == 0)
        {
            return 0;
        }
        assertEquals("the chat's words for no camera", GroupRelayedHistoryTest.AppStrings.value("attach_no_camera"),
                     ShadowToast.getTextOfLatestToast());
        return ShadowToast.shownToastCount();
    }

    /**
     * The call screen with the app's words: Robolectric has none of the app's resources here, so the words come from
     * the app's strings as it shows them in English (GroupRelayedHistoryTest.AppStrings).
     */
    public static class WordsCallingActivity extends CallingActivity
    {
        private Resources words;

        @Override
        public Resources getResources()
        {
            final Context base = getBaseContext();
            if (base == null)
            {
                return super.getResources();
            }
            if (words == null)
            {
                words = new GroupRelayedHistoryTest.AppStrings(base).getResources();
            }
            return words;
        }
    }

    private static byte[] filled(final byte[] buffer, final byte fill)
    {
        Arrays.fill(buffer, fill);
        return buffer;
    }

    /** A frame of the camera held, its bytes all {@code fill}, through to toxav. */
    private void frame(final byte fill)
    {
        final Cameras camera = shadow(held());
        camera.invokePreviewCallback(filled(camera.getAddedCallbackBuffers().get(0), fill));
        runTasks();
    }

    /** The frames' work in the order it came, then what it hands back to the main thread. */
    private void runTasks()
    {
        final List<Runnable> now = new ArrayList<>(tasks);
        tasks.clear();
        for (final Runnable task : now)
        {
            task.run();
        }
        shadowOf(Looper.getMainLooper()).idle();
    }

    @Test
    public void flip_turns_to_the_back_camera_and_to_the_front_one_again_and_lets_the_one_before_go()
    {
        cameraAsked();
        final Camera front = held();
        assertShows("the call's start", FRONT, true, front);
        activity.toggle_camera();
        final Camera back = held();
        assertShows("the first Flip", BACK, false, back);
        assertTrue("the front camera is let go", shadow(front).isReleased());
        activity.toggle_camera();
        assertShows("the second Flip", FRONT, true, held());
        assertTrue("the back camera is let go", shadow(back).isReleased());
        activity.toggle_camera();
        assertShows("the third Flip", BACK, false, held());
        assertEquals("a Flip that turns says nothing", 0, ShadowToast.shownToastCount());
    }

    @Test
    public void the_screen_coming_back_keeps_the_camera_that_shows()
    {
        cameraAsked();
        final Camera front = held();
        // onStart and onResume, as after the home screen, the screen off or picture in picture.
        cameraAsked();
        cameraAsked();
        assertSame("the camera that shows stays", front, held());
        assertShows("the screen back", FRONT, true, held());
    }

    @Test
    public void a_camera_the_system_took_away_opens_again_as_the_screen_comes_back()
    {
        cameraAsked();
        final Camera front = held();
        final Camera.ErrorCallback told = ReflectionHelpers.getField(front, "mErrorCallback");
        if (told != null)
        {
            told.onError(Camera.CAMERA_ERROR_EVICTED, front);
        }
        cameraAsked();
        assertNotSame("a camera of its own again", front, held());
        assertTrue("the one taken away is let go", shadow(front).isReleased());
        assertShows("the screen back", FRONT, true, held());
    }

    @Test
    public void the_camera_chosen_stays_as_the_screen_comes_back()
    {
        cameraAsked();
        activity.toggle_camera();
        // The screen out of sight lets the camera go (screen_gone); coming back it asks twice.
        CameraWrapper.getInstance().doStopCamera();
        cameraAsked();
        cameraAsked();
        assertShows("the screen back after a Flip", BACK, false, held());
        activity.toggle_camera();
        assertShows("Flip after it", FRONT, true, held());
    }

    @Test
    public void a_flip_to_a_camera_that_does_not_open_leaves_the_call_with_the_one_it_had()
    {
        cameraAsked();
        Cameras.refused.add(BACK);
        activity.toggle_camera();
        assertShows("Flip to a camera that does not open", FRONT, true, held());
        assertEquals("the Flip that could not turn says so", 1, saidNoCamera());
        Cameras.refused.clear();
        activity.toggle_camera();
        assertShows("Flip once it opens", BACK, false, held());
        assertEquals("the Flip that turned says nothing", 1, saidNoCamera());
    }

    @Test
    public void a_flip_to_a_camera_that_refuses_its_parameters_leaves_the_call_with_the_one_it_had()
    {
        cameraAsked();
        Cameras.refusing_parameters.add(BACK);
        activity.toggle_camera();
        assertShows("Flip to a camera that shows nothing", FRONT, true, held());
        assertEquals("the Flip that could not turn says so", 1, saidNoCamera());
    }

    @Test
    public void flip_with_one_camera_keeps_it()
    {
        ShadowCamera.clearCameraInfo();
        addCamera(0, Camera.CameraInfo.CAMERA_FACING_FRONT, 270);
        cameraAsked();
        final Camera only = held();
        assertShows("the call's start", 0, true, only);
        activity.toggle_camera();
        assertSame("Flip keeps the one camera", only, held());
        assertShows("Flip with one camera", 0, true, held());
        assertEquals("the Flip with no camera on that side says so", 1, saidNoCamera());
    }

    @Test
    public void flip_stands_only_with_a_camera_on_each_side()
    {
        assertTrue("a camera at the back and one at the front", cameraEachSide());
        ShadowCamera.clearCameraInfo();
        addCamera(0, Camera.CameraInfo.CAMERA_FACING_FRONT, 270);
        assertFalse("the front camera alone", cameraEachSide());
        ShadowCamera.clearCameraInfo();
        addCamera(0, Camera.CameraInfo.CAMERA_FACING_BACK, 90);
        assertFalse("the back camera alone", cameraEachSide());
        ShadowCamera.clearCameraInfo();
        assertFalse("no camera", cameraEachSide());
    }

    /** The call screen starts on the front camera for each new call; a Flip holds only for the call it came in. */
    @Test
    public void a_new_call_starts_on_the_front_camera() throws IOException
    {
        final String activity = new String(Files.readAllBytes(Paths.get(
                "src/main/java/com/zoffcc/applications/trifa/CallingActivity.java")), StandardCharsets.UTF_8);
        final int start = activity.indexOf("protected void onCreate(Bundle savedInstanceState)");
        assertTrue("the screen's start", start >= 0);
        final String create = activity.substring(start, activity.indexOf("\n    }\n", start));
        assertTrue("the new screen of a call turns to the front camera",
                   create.contains("active_camera_type = FRONT_CAMERA_USED;"));
    }

    @Test
    public void the_call_starts_on_the_back_camera_where_the_front_one_does_not_open_and_knows_it()
    {
        Cameras.refused.add(FRONT);
        cameraAsked();
        assertShows("the call's start without its front camera", BACK, false, held());
        Cameras.refused.clear();
        activity.toggle_camera();
        assertShows("Flip to the front camera once it opens", FRONT, true, held());
    }

    @Test
    public void frames_go_to_the_other_side_after_each_flip_at_the_size_of_the_camera_in_use()
    {
        // The turned frame is handed on whole: the phone's H.264 chip takes the array as it is (feed_h264_encoder).
        final List<Integer> handed = new ArrayList<>();
        cameraAsked();
        frame((byte) 0x11);
        handed.add(CameraWrapper.data_new.length);
        activity.toggle_camera();
        frame((byte) 0x22);
        handed.add(CameraWrapper.data_new.length);
        activity.toggle_camera();
        frame((byte) 0x33);
        handed.add(CameraWrapper.data_new.length);
        activity.toggle_camera();
        frame((byte) 0x44);
        handed.add(CameraWrapper.data_new.length);
        // The ladder of the call (task 55) keeps the 480 lines of the front camera for the back one until the rate has
        // held a while (no time passes here): the back camera's 720 by 1280 goes out as 480 by 848.
        assertEquals("upright: the front camera's 480 by 640, the back one's at the ladder's 480 lines",
                     Arrays.asList("480x640:17", "480x848:34", "480x640:51", "480x848:68"), Native.sent);
        assertEquals("each frame handed on in an array of its own size",
                     Arrays.asList(640 * 480 * 3 / 2, BACK_BYTES, 640 * 480 * 3 / 2, BACK_BYTES), handed);
    }

    @Test
    public void a_frame_larger_than_any_before_goes_out_whole()
    {
        // The front camera's frames came first; the back camera's full frames come once the ladder of the call has held
        // its rate a while (task 55), larger than any frame before.
        cameraAsked();
        frame((byte) 0x11);
        activity.toggle_camera();
        frame((byte) 0x22);
        SystemClock.sleep(CallVideoLadder.UP_HOLD_MS);
        frame((byte) 0x33);
        assertEquals("the back camera's 720 by 1280 whole once the ladder has held its rate",
                     Arrays.asList("480x640:17", "480x848:34", "720x1280:51"), Native.sent);
    }

    @Test
    public void frames_of_the_camera_before_a_flip_and_their_buffers_stay_with_it()
    {
        cameraAsked();
        final Cameras front = shadow(held());
        // Two frames of the front camera still on their way as Flip is pressed.
        front.invokePreviewCallback(filled(front.getAddedCallbackBuffers().get(0), (byte) 0x11));
        front.invokePreviewCallback(filled(front.getAddedCallbackBuffers().get(1), (byte) 0x11));
        activity.toggle_camera();
        final Cameras back = shadow(held());
        back.invokePreviewCallback(filled(back.getAddedCallbackBuffers().get(0), (byte) 0x77));
        runTasks();
        assertEquals("only the back camera's frame goes out after the Flip", Collections.singletonList("720x1280:119"),
                     Native.sent);
        for (final byte[] buffer : back.getAddedCallbackBuffers())
        {
            assertEquals("the back camera gets buffers of its own frames only", BACK_BYTES, buffer.length);
        }
    }
}
