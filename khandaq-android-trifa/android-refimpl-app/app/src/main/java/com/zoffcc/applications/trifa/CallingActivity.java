/**
 * [TRIfA], Java part of Tox Reference Implementation for Android
 * Copyright (C) 2017 Zoff <zoff@zoff.cc>
 * <p>
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU General Public License
 * version 2 as published by the Free Software Foundation.
 * <p>
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License
 * along with this program; if not, write to the
 * Free Software Foundation, Inc., 51 Franklin Street, Fifth Floor,
 * Boston, MA  02110-1301, USA.
 */

package com.zoffcc.applications.trifa;

import org.khandaq.messenger.BuildConfig;
import org.khandaq.messenger.R;

import android.content.res.Configuration;
import androidx.annotation.NonNull;

import android.Manifest;
import android.annotation.TargetApi;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.app.KeyguardManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.hardware.display.DisplayManager;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.PowerManager;
import android.preference.PreferenceManager;
import android.util.Log;
import android.view.MotionEvent;
import android.graphics.SurfaceTexture;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import com.etiennelawlor.discreteslider.library.ui.DiscreteSlider;
import com.google.speech.levelmeter.BarLevelDrawable;
import com.mikepenz.google_material_typeface_library.GoogleMaterial;
import com.mikepenz.iconics.IconicsDrawable;

import java.io.IOException;
import java.nio.ByteBuffer;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.RequiresApi;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.content.ContextCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.lifecycle.Lifecycle;

import static android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM;
import static com.zoffcc.applications.nativeaudio.NativeAudio.get_aec_active;
import static com.zoffcc.applications.nativeaudio.NativeAudio.get_vu_in;
import static com.zoffcc.applications.nativeaudio.NativeAudio.get_vu_out;
import static com.zoffcc.applications.nativeaudio.NativeAudio.na_set_audio_play_volume_percent;
import static com.zoffcc.applications.nativeaudio.NativeAudio.na_set_call_playback_gain;
import static com.zoffcc.applications.nativeaudio.NativeAudio.set_aec_active;
import static com.zoffcc.applications.nativeaudio.NativeAudio.set_gainprocessing_active;
import static com.zoffcc.applications.nativeaudio.NativeAudio.set_rnnoise_active;
import static com.zoffcc.applications.trifa.CameraWrapper.camera_preview_call_back_ts_first_frame;
import static com.zoffcc.applications.trifa.CameraWrapper.getRotation;
import static com.zoffcc.applications.trifa.CustomVideoImageView.video_output_orentation_update;
import static com.zoffcc.applications.trifa.HeadsetStateReceiver.isBluetoothConnected;
import static com.zoffcc.applications.trifa.HelperFriend.tox_friend_by_public_key__wrapper;
import static com.zoffcc.applications.trifa.HelperGeneric.applyActiveCallVideoBitrate;
import static com.zoffcc.applications.trifa.HelperGeneric.applyCallStreamVolume;
import static com.zoffcc.applications.trifa.HelperGeneric.reset_audio_mode;
import static com.zoffcc.applications.trifa.HelperGeneric.set_audio_to_ear;
import static com.zoffcc.applications.trifa.HelperGeneric.set_audio_to_headset;
import static com.zoffcc.applications.trifa.HelperGeneric.set_audio_to_loudspeaker;
import static com.zoffcc.applications.trifa.HelperGeneric.set_calling_audio_mode;
import static com.zoffcc.applications.trifa.HelperGeneric.update_bitrates;
import static com.zoffcc.applications.trifa.HelperGeneric.update_fps;
import static com.zoffcc.applications.trifa.MainActivity.GLOBAL_AV_BUFFER_MS;
import static com.zoffcc.applications.trifa.MainActivity.PREF__X_misc_button_enabled;
import static com.zoffcc.applications.trifa.MainActivity.PREF__allow_screen_off_in_audio_call;
import static com.zoffcc.applications.trifa.MainActivity.PREF__audio_play_volume_percent;
import static com.zoffcc.applications.trifa.MainActivity.PREF__h264_encoder_use_intra_refresh;
import static com.zoffcc.applications.trifa.MainActivity.PREF__use_H264_hw_encoding;
import static com.zoffcc.applications.trifa.MainActivity.PREF__gainprocessing_active;
import static com.zoffcc.applications.trifa.MainActivity.PREF__rnnoise_active;
import static com.zoffcc.applications.trifa.MainActivity.PREF__use_software_aec;
import static com.zoffcc.applications.trifa.MainActivity.PREF__video_call_quality;
import static com.zoffcc.applications.trifa.MainActivity.PREF__video_cam_resolution;
import static com.zoffcc.applications.trifa.MainActivity.PREF__video_play_delay_ms;
import static com.zoffcc.applications.trifa.MainActivity.audio_manager_s;
import static com.zoffcc.applications.trifa.MainActivity.context_s;
import static com.zoffcc.applications.trifa.MainActivity.set_audio_play_volume_percent;
import static com.zoffcc.applications.trifa.MainActivity.tox_friend_get_connection_status;
import static com.zoffcc.applications.trifa.MainActivity.tox_set_onion_active;
import static com.zoffcc.applications.trifa.MainActivity.toxav_answer;
import static com.zoffcc.applications.trifa.MainActivity.toxav_bit_rate_set;
import static com.zoffcc.applications.trifa.MainActivity.toxav_option_set;
import static com.zoffcc.applications.trifa.TRIFAGlobals.GLOBAL_AUDIO_BITRATE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.GLOBAL_INIT_PLAY_DELAY;
import static com.zoffcc.applications.trifa.TRIFAGlobals.GLOBAL_PLAY_DELAY_SETTING_NAME;
import static com.zoffcc.applications.trifa.TRIFAGlobals.GLOBAL_VIDEO_BITRATE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.VIDEO_ENCODER_MAX_BITRATE_HIGH;
import static com.zoffcc.applications.trifa.TRIFAGlobals.VIDEO_ENCODER_MAX_BITRATE_LOW;
import static com.zoffcc.applications.trifa.TRIFAGlobals.VIDEO_ENCODER_MAX_BITRATE_MED;
import static com.zoffcc.applications.trifa.TRIFAGlobals.VIDEO_ENCODER_MAX_QUANTIZER_HIGH;
import static com.zoffcc.applications.trifa.TRIFAGlobals.VIDEO_ENCODER_MAX_QUANTIZER_LOW;
import static com.zoffcc.applications.trifa.TRIFAGlobals.VIDEO_ENCODER_MAX_QUANTIZER_MED;
import static com.zoffcc.applications.trifa.TRIFAGlobals.VIDEO_ENCODER_MIN_BITRATE_HIGH;
import static com.zoffcc.applications.trifa.TRIFAGlobals.VIDEO_ENCODER_MIN_BITRATE_LOW;
import static com.zoffcc.applications.trifa.TRIFAGlobals.VIDEO_ENCODER_MIN_BITRATE_MED;

public class CallingActivity extends KqActivity implements CameraWrapper.CamOpenOverCallback, SensorEventListener
{
    // private static final boolean AUTO_HIDE = true;
    // private static final int AUTO_HIDE_DELAY_MILLIS = 1000;
    // private static final int UI_ANIMATION_DELAY = 300;
    static final int FRONT_CAMERA_USED = 1;
    static final int BACK_CAMERA_USED = 2;
    static int active_camera_type = FRONT_CAMERA_USED;
    static CustomVideoImageView mContentView;
    private Thread Videocall_audio_play_thread = null;
    private boolean Videocall_audio_play_thread_running = false;
    static ViewGroup calling_activity_top_viewgroup_vg;
    static ImageView caller_avatar_view;
    static ImageButton accept_button = null;
    ImageButton decline_button = null;
    static ImageButton camera_toggle_button = null;
    // KHANDAQ (task 33): Camera, the switch of our camera in every answered call (AirCallStage.cameraSwitchShown).
    static ImageButton camera_switch_button = null;
    static ImageButton mute_button = null;
    static ImageButton audio_speaker_button = null; // KHANDAQ (#F2a): loudspeaker toggle in the bottom row
    static Button video_box_speaker_button = null;
    static Button video_box_aec_button = null;
    static View video_speaker_aec = null;
    static View video_box_aec = null;
    ImageButton misc_button = null;
    TextView misc_button_pad = null;
    static View calling_friend_online_status = null;
    static ImageView audio_device_icon = null;
    static TextView top_text_line = null;
    static CallingActivity ca = null;
    static String top_text_line_str1 = "";
    static String top_text_line_str2 = "";
    static String top_text_line_str3 = "";
    static String top_text_line_str4 = "";
    Handler callactivity_handler = null;
    static Handler callactivity_handler_s = null;
    static boolean trifa_is_MicrophoneMute = false;
    private static final String TAG = "trifa.CallingActivity";
    static CameraSurfacePreview cameraSurfacePreview = null;
    // KHANDAQ (calls stage, 26.11): the screen's stage (both pictures, the header, the controls), main thread.
    static AirCallStageController call_stage = null;
    static CameraDrawingOverlay drawingOverlay = null;
    static float mPreviewRate = -1f;
    static AudioRecording audio_thread = null;
    static AudioReceiver audio_receiver_thread = null;
    private SensorManager sensor_manager = null;
    private Sensor proximity_sensor = null;
    private Sensor accelerometer_sensor = null;
    static int device_orientation = 0;
    public static String channelId = "";
    static NotificationChannel notification_channel_call_audio_play_service = null;
    static NotificationManager nmn3 = null;
    PowerManager pm = null;
    PowerManager.WakeLock wl1 = null;
    PowerManager.WakeLock wl2 = null;
    static TextView right_top_text_1 = null;
    static TextView right_top_text_1b = null;
    static TextView right_top_text_2 = null;
    static TextView right_top_text_3 = null;
    static TextView right_top_text_4 = null;
    static TextView right_left_text_1 = null;
    static TextView debug001_text = null;
    static View box_right_volumeslider_01 = null;
    static SeekBar volume_slider_seekbar_01 = null;
    View box_right_video_add_delay_slider_01 = null;
    static SeekBar video_add_delay_slider_seekbar_01 = null;
    static TextView video_add_delay_slider_infotext_01 = null;
    BarLevelDrawable audio_bar_in_v = null;
    BarLevelDrawable audio_bar_out_v = null;
    static int activity_state = 0;
    com.etiennelawlor.discreteslider.library.ui.DiscreteSlider quality_slider = null;
    TextView text_vq_low = null;
    TextView text_vq_med = null;
    TextView text_vq_high = null;
    static View video_box_self_preview_01 = null;
    static View video_box_left_top_01 = null;
    static View video_box_right_top_01 = null;
    final static String MIME_TYPE = "video/avc";   // H.264 Advanced Video Coding
    final static int FRAME_RATE = 30;
    final static int IFRAME_INTERVAL = 2;
    final static int IFRAME_INTERVAL_START = 2;
    private static MediaCodec.BufferInfo mBufferInfo;
    private static MediaCodec mEncoder;
    private static MediaPlayer mMediaPlayer = null;
    private static MediaFormat video_encoder_format = null;
    private static int video_encoder_width = 640; // start a dummy start value, DO NOT CHANGE
    private static int video_encoder_height = 480; // start a dummy start value, DO NOT CHANGE
    private static int v_bitrate_bits_per_second = 1500 * 1000;
    private static long encode_last_v_bitrate_change = -1;
    public static byte[] global_sps_pps_nal_unit_bytes = null;
    public static int send_sps_pps_every_x_frames_current = 0;
    public static int send_sps_pps_every_x_frames = 2;
    public static int set_vdelay_every_x_frames_current = 0;
    public static int set_vdelay_every_x_frames = 100;
    private static float slider_alpha = 0.3f;
    static boolean camera_toggle_button_pressed = false;
    static boolean pendingCameraOpen = false;
    private Runnable pendingCallPermissionAction = null;
    // KHANDAQ (redesign, stage 3b): the head of the screen (the name, the state in right_left_text_1, the
    // link), the word under Decline or End, and the answer that waits for access.
    private TextView call_name = null;
    private AirLinkMarkView call_link_mark = null;
    private TextView call_link_text = null;
    private TextView call_decline_label = null;
    /**
     * KHANDAQ (SEC-05; docs/DESIGN-spaces.md 9.4): the screen keeps who calls to itself now: "Incoming call" without
     * the name or the photo (show_person).
     */
    private boolean person_hidden = false;
    private boolean call_state_is_timer = false;
    /** KHANDAQ (accessibility A-16, docs/CALL-SPEECH.md): the state line says "Connected" as the call is up. */
    private CallStateSpeech call_state_speech = null;
    /** With video was pressed; the camera still decides (performIncomingCallAcceptance). */
    private boolean answer_with_video = false;
    /**
     * KHANDAQ (redesign v2, C07): With video on a call that came with sound alone: answered as Answer answers it, then
     * our camera on as Camera does (switch_own_camera, task 33), its permission asked as there.
     */
    private boolean camera_after_answer = false;
    /** The dialog that says why access is missing, over this screen; dismissed with it. */
    private AlertDialog call_explanation = null;
    /** True while a call that could not go on without the microphone is explained: the dialog closes the screen. */
    private volatile boolean explaining_call_end = false;
    static byte[] arr_h264_enc = null;

    private static MediaCodec.BufferInfo mBufferInfo_h264_decoder;
    private static MediaCodec mDecoder_h264;
    private static MediaFormat video_decoder_h264_format = null;
    private static DetectHeadset dh = null;
    public static long calling_activity_start_ms = 0;
    private static int BUFFER_DEQUEUE_TIMEOUT_US = 0; // "us" fetch encoded data from encoder
    private static int BUFFER_DEQUEUE_FEEDER_TIMEOUT_US = 0; // "us" feed raw data to encoder

    static Object VIDEO_ROTATION_LOCK = new Object();

    /** KHANDAQ (call-screen report, 17 Aug): true while the user has tapped their own preview away. */
    static boolean self_preview_hidden = false;

    /**
     * Show or hide the self-camera preview as a WHOLE — container, border frame and all.
     *
     * The old behaviour set alpha 0 on the camera surface alone and left the 5dp border frame drawn,
     * so the frame stayed on screen filled with the full-screen remote video showing through it. To
     * the user that reads as "tapping my own camera shows the other person", which is exactly how it
     * was reported. Hiding the container removes the frame too, and a tap on the remote video
     * restores it — the only way back, so it must stay wired (CustomVideoImageView.onTouch).
     */
    static void set_self_preview_hidden(final boolean hidden)
    {
        try
        {
            if (video_box_self_preview_01 == null)
            {
                return;
            }
            self_preview_hidden = hidden;
            final View box = video_box_self_preview_01;
            final Runnable apply = () -> {
                try
                {
                    box.setVisibility(hidden ? View.GONE : View.VISIBLE);
                    // Undo any leftover transparency from the previous behaviour: a preview restored
                    // while still alpha 0 would look identical to the bug being fixed here.
                    final View surface = box.findViewById(R.id.camera_surfaceview);
                    if (surface != null) { surface.setAlpha(1.0f); }
                }
                catch (Exception ignored)
                {
                }
            };
            if (callactivity_handler_s != null) { callactivity_handler_s.post(apply); }
            else { apply.run(); }
        }
        catch (Exception e)
        {
            Log.w(TAG, "set_self_preview_hidden:EE:" + e.getMessage());
        }
    }

    // KHANDAQ (#130): Picture-in-Picture. Pressing Home during a call shrinks the call into a floating
    // window (the remote video keeps rendering + the call stays alive while using other apps); the control
    // chrome (sliders, buttons, status/overlay boxes, self-preview) is hidden in PiP and restored on exit.
    private final java.util.HashMap<View, Integer> pip_hidden_views = new java.util.HashMap<>();
    private static final int[] PIP_HIDE_IDS = {
            R.id.quality_slider_container, R.id.bottom, R.id.top_text_line,
            R.id.calling_friend_online_status, R.id.video_box_self_preview_01,
            R.id.video_box_left_top_01, R.id.video_box_right_top_01, R.id.video_box_aec,
            R.id.video_speaker_aec, R.id.video_box_right_volumeslider_01,
            R.id.video_box_right_video_add_delay_slider_01,
            R.id.audio_bar_in_v, R.id.audio_bar_out_v, R.id.debug001, R.id.caller_avatar_view,
            R.id.air_call_title_line, R.id.air_call_link_row, R.id.air_call_top_bar
    };

    @Override
    public void onUserLeaveHint()
    {
        super.onUserLeaveHint();
        // KHANDAQ (CALL-04, task 53): Android 8 to 11 are asked here; Android 12 and later take the screen in
        // themselves (update_call_picture).
        if (AirCallOnTop.enterAsLeaving(Build.VERSION.SDK_INT, canEnterPip(), Callstate.state, explaining_call_end,
                                        isFinishing()))
        {
            enterPipIfPossible();
        }
    }

    /** Picture in picture is there: Android 8 and later on a device that has it. */
    private boolean canEnterPip()
    {
        return (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O)
               && getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE);
    }

    private void enterPipIfPossible()
    {
        // KHANDAQ (redesign, stage 3b): no picture in picture for a call that is over (Open Settings in the
        // access dialog leaves the screen as well). CALL-04 (task 53): the rule is AirCallOnTop's.
        if (!AirCallOnTop.pictureInPicture(canEnterPip(), Callstate.state, explaining_call_end, isFinishing()))
        {
            return;
        }
        try
        {
            enterPictureInPictureMode(call_picture_params());
        }
        catch (Exception e)
        {
            Log.w(TAG, "enterPipIfPossible:EE:" + e.getMessage());
        }
    }

    /**
     * KHANDAQ (CALL-04, task 53): the call's picture in picture, upright at 9:16 as the call screen stands, and on
     * Android 12 and later whether the system takes the screen in by itself as the person leaves it. Each request
     * carries that, as one without it would leave the system's last answer standing after the screen came back.
     */
    private android.app.PictureInPictureParams call_picture_params()
    {
        final android.app.PictureInPictureParams.Builder builder = new android.app.PictureInPictureParams.Builder()
                .setAspectRatio(new android.util.Rational(9, 16));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        {
            builder.setAutoEnterEnabled(AirCallOnTop.autoEnter(Build.VERSION.SDK_INT, canEnterPip(), Callstate.state,
                                                               explaining_call_end, isFinishing()));
        }
        return builder.build();
    }

    /**
     * KHANDAQ (CALL-04, task 53): Android 12 and later take the call screen into picture in picture as the person
     * leaves it, before the screen hears of it, so they are told whenever the rule's answer can change: as the screen
     * comes back, as it starts to say why a call could not go on, and as the call ends. A device without picture in
     * picture is told nothing (the system refuses the request there).
     */
    private void update_call_picture()
    {
        if ((Build.VERSION.SDK_INT < Build.VERSION_CODES.S) || !canEnterPip())
        {
            return;
        }
        try
        {
            setPictureInPictureParams(call_picture_params());
        }
        catch (Exception e)
        {
            Log.w(TAG, "update_call_picture:EE:" + e.getMessage());
        }
    }

    @Override
    public void onPictureInPictureModeChanged(boolean isInPictureInPictureMode,
                                              android.content.res.Configuration newConfig)
    {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig);
        setControlsHiddenForPip(isInPictureInPictureMode);
        if (call_stage != null)
        {
            call_stage.setPictureInPicture(isInPictureInPictureMode);
        }
        // KHANDAQ (CALL-04, task 53): the picture's close: the screen was stopped in the picture, so onStop kept our
        // camera; it is out of sight now.
        if (AirCallOnTop.pictureClosed(isInPictureInPictureMode,
                                       getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.STARTED)))
        {
            screen_gone();
        }
    }

    private void setControlsHiddenForPip(final boolean hide)
    {
        try
        {
            if (hide)
            {
                for (final int id : PIP_HIDE_IDS)
                {
                    final View v = findViewById(id);
                    if (v != null && !pip_hidden_views.containsKey(v))
                    {
                        pip_hidden_views.put(v, v.getVisibility());
                        v.setVisibility(View.GONE);
                    }
                }
            }
            else
            {
                for (final java.util.Map.Entry<View, Integer> e : pip_hidden_views.entrySet())
                {
                    if (e.getKey() != null)
                    {
                        e.getKey().setVisibility(e.getValue());
                    }
                }
                pip_hidden_views.clear();
            }
        }
        catch (Exception ex)
        {
            Log.w(TAG, "setControlsHiddenForPip:EE:" + ex.getMessage());
        }
    }

    /**
     * KHANDAQ (calls stage, 26.11): the call screen is dark in both app themes and the same in both (R12): it
     * takes the night resources whatever the app's theme is, so the ground, the circles and the bars that slide
     * in are those of the dark theme, as on iOS. Set before AppCompat makes the base context, it applies at
     * creation and recreates nothing.
     */
    @Override
    protected void attachBaseContext(final Context newBase)
    {
        getDelegate().setLocalNightMode(AppCompatDelegate.MODE_NIGHT_YES);
        super.attachBaseContext(newBase);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState)
    {
        // startActivity called from non-Activity context
        HelperGeneric.logI(TAG, "onCreate:01");

        try
        {
            ConfGroupAudioService.stop_me(false);
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }

        if (Build.VERSION.SDK_INT >= 27)
        {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
            // KHANDAQ (calls, 27.11): the screen stays on through the call, as below 27, where the flag went in with
            // the others. Only the buttons kept it on here, so with them away (picture in picture) the screen could
            // go off and send the app to the background, where Android silences the microphone of an app that runs
            // no microphone service. The proximity sensor still turns it off at the ear.
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            KeyguardManager keyguardManager = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
            if (keyguardManager != null)
            {
                // KHANDAQ (SEC-05): once the phone's lock has gone from over the screen, it may name who calls.
                keyguardManager.requestDismissKeyguard(this, new KeyguardManager.KeyguardDismissCallback()
                {
                    @Override
                    public void onDismissSucceeded()
                    {
                        show_person();
                    }
                });
            }
        }
        else
        {

            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED |
                                 WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD);
            getWindow().addFlags(
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        }

        super.onCreate(savedInstanceState);
        // Back does not close the call screen. KHANDAQ (0.2.56): through the dispatcher, as Android 16 no
        // longer calls onBackPressed for an app that targets it.
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true)
        {
            @Override
            public void handleOnBackPressed()
            {
                // KHANDAQ (CALL-04, task 53): Back minimises a call that picture in picture can take, as the
                // minimise does; otherwise it still does nothing.
                if (AirCallOnTop.backMinimises(canEnterPip(), Callstate.state, explaining_call_end, isFinishing()))
                {
                    enterPipIfPossible();
                }
            }
        });

        // KHANDAQ (redesign, stage 3b): rebuilt by the system (a theme change) after the call ended, for
        // instance under the microphone explanation: there is no call to show, so the screen goes.
        if ((savedInstanceState != null) && (Callstate.state == 0))
        {
            HelperGeneric.logI(TAG, "onCreate:recreated after the call ended");
            finish();
            return;
        }

        calling_activity_start_ms = System.currentTimeMillis();

        HelperGeneric.logI(TAG, "onCreate:02");

        dh = new DetectHeadset(this);

        setContentView(R.layout.activity_calling);
        style_call_window();

        // KHANDAQ (ringtone fix): the moment our own call screen is up, cancel the incoming-call
        // notification so its ringtone channel can't overlap with the Activity ringtone ("several at once").
        try { org.khandaq.messenger.HelperCallNotification.cancel(this); } catch (Exception ignored) {}

        SharedPreferences settings_cs1 = PreferenceManager.getDefaultSharedPreferences(getApplicationContext());
        PREF__video_play_delay_ms = settings_cs1.getInt(GLOBAL_PLAY_DELAY_SETTING_NAME, GLOBAL_INIT_PLAY_DELAY);
        HelperGeneric.logI(TAG, "pref:get:PREF__video_play_delay_ms=" + PREF__video_play_delay_ms);
        PREF__audio_play_volume_percent = settings_cs1.getInt("audio_play_volume_percent", 100);
        HelperGeneric.logI(TAG, "pref:get:PREF__audio_play_volume_percent=" + PREF__audio_play_volume_percent);

        top_text_line = (TextView) findViewById(R.id.top_text_line);
        accept_button = (ImageButton) findViewById(R.id.accept_button);
        decline_button = (ImageButton) findViewById(R.id.decline_button);
        camera_toggle_button = (ImageButton) findViewById(R.id.camera_toggle_button);
        camera_switch_button = (ImageButton) findViewById(R.id.camera_switch_button);
        mute_button = (ImageButton) findViewById(R.id.mute_button);
        audio_speaker_button = (ImageButton) findViewById(R.id.audio_speaker_button); // KHANDAQ (#F2a)
        video_box_aec_button = findViewById(R.id.video_box_aec_button);
        video_box_speaker_button = findViewById(R.id.video_box_speaker_button);
        video_box_aec = findViewById(R.id.video_box_aec);
        video_speaker_aec = findViewById(R.id.video_speaker_aec);
        audio_device_icon = (ImageView) findViewById(R.id.audio_device_icon);
        misc_button = (ImageButton) findViewById(R.id.misc_button);
        misc_button_pad = (TextView) findViewById(R.id.misc_button_pad);
        calling_friend_online_status = (View) findViewById(R.id.calling_friend_online_status);
        call_name = findViewById(R.id.air_call_name);
        call_link_mark = findViewById(R.id.air_call_link_mark);
        call_link_text = findViewById(R.id.air_call_link_text);
        call_decline_label = findViewById(R.id.air_call_decline_label);

        int link_status = -1;
        try
        {
            final long call_friend_num = tox_friend_by_public_key__wrapper(Callstate.friend_pubkey);
            if (call_friend_num >= 0)
            {
                int conn_status = tox_friend_get_connection_status(call_friend_num);
                link_status = conn_status;
                if (conn_status == ToxVars.TOX_CONNECTION.TOX_CONNECTION_UDP.value)
                {
                    calling_friend_online_status.setBackgroundColor(Color.parseColor("#04b431"));
                }
                else if (conn_status == ToxVars.TOX_CONNECTION.TOX_CONNECTION_TCP.value)
                {
                    calling_friend_online_status.setBackgroundColor(Color.parseColor("#ffce00"));
                }
                else
                {
                    calling_friend_online_status.setBackgroundColor(Color.parseColor("#ff0000"));
                }
            }
            else
            {
                calling_friend_online_status.setBackgroundColor(Color.parseColor("#ff0000"));
            }
        }
        catch (Exception e)
        {
            Log.w(TAG, "onCreate:conn_status:EE:" + e.getMessage());
            calling_friend_online_status.setBackgroundColor(Color.parseColor("#ff0000"));
        }
        show_call_link(link_status);

        audio_bar_in_v = (BarLevelDrawable) findViewById(R.id.audio_bar_in_v);
        audio_bar_out_v = (BarLevelDrawable) findViewById(R.id.audio_bar_out_v);

        trifa_is_MicrophoneMute = false;
        ca = this;

        sensor_manager = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        proximity_sensor = sensor_manager.getDefaultSensor(Sensor.TYPE_PROXIMITY);
        accelerometer_sensor = sensor_manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        pm = (PowerManager) getSystemService(Context.POWER_SERVICE);

        callactivity_handler = new Handler(getMainLooper());
        callactivity_handler_s = callactivity_handler;

        // set volume control -------------
        try
        {
            setVolumeControlStream(AudioManager.STREAM_VOICE_CALL);
        }
        catch (Exception e2)
        {
            e2.printStackTrace();
        }

        // set volume control -------------

        boolean mVisible = true;
        mContentView = (CustomVideoImageView) findViewById(R.id.video_view);

        calling_activity_top_viewgroup_vg = (ViewGroup) findViewById(R.id.calling_activity_top_viewgroup);

        caller_avatar_view = (ImageView) findViewById(R.id.caller_avatar_view);

        video_box_self_preview_01 = findViewById(R.id.video_box_self_preview_01);
        video_box_left_top_01 = findViewById(R.id.video_box_left_top_01);
        video_box_right_top_01 = findViewById(R.id.video_box_right_top_01);

        video_box_self_preview_01.setVisibility(View.INVISIBLE);
        video_box_left_top_01.setVisibility(View.INVISIBLE);
        video_box_right_top_01.setVisibility(View.INVISIBLE);

        // KHANDAQ (calls stage, 26.11): the stage lays out both pictures, the header and the controls by the
        // call stage spec. A tap on your own picture swaps it with the other person's (R6) instead of putting
        // it away (call-screen report, 17 Aug); a drag throws it to a corner, and the long press of #130 still
        // makes it bigger.
        self_preview_hidden = false;
        call_stage = new AirCallStageController(this);

        volume_slider_seekbar_01 = (SeekBar) findViewById(R.id.volume_slider_seekbar);
        video_add_delay_slider_seekbar_01 = (SeekBar) findViewById(R.id.video_add_delay_slider_seekbar);
        video_add_delay_slider_infotext_01 = (TextView) findViewById(R.id.video_add_delay_slider_infotext);

        box_right_volumeslider_01 = (View) findViewById(R.id.video_box_right_volumeslider_01);
        box_right_volumeslider_01.setVisibility(View.VISIBLE);
        box_right_volumeslider_01.setAlpha(slider_alpha);


        volume_slider_seekbar_01.setOnTouchListener(new View.OnTouchListener()
        {
            @Override
            public boolean onTouch(View v, MotionEvent event)
            {
                // HelperGeneric.logI(TAG, "volume_slider_seekbar_01.setOnTouchListener:touch:action:" + event.getAction());

                if (event.getAction() == MotionEvent.ACTION_UP)
                {
                    try
                    {
                        box_right_volumeslider_01.setAlpha(slider_alpha);
                    }
                    catch (Exception e)
                    {
                        e.printStackTrace();
                        HelperGeneric.logI(TAG, "volume_slider_seekbar_01.setOnTouchListener:touch:001:EE:" + e.getMessage());
                    }
                }
                else if ((event.getAction() == MotionEvent.ACTION_DOWN) ||
                         (event.getAction() == MotionEvent.ACTION_CANCEL))
                {
                    try
                    {
                        box_right_volumeslider_01.setAlpha(1.0f);
                    }
                    catch (Exception e)
                    {
                        e.printStackTrace();
                        HelperGeneric.logI(TAG, "volume_slider_seekbar_01.setOnTouchListener:touch:001:EE:" + e.getMessage());
                    }
                }
                return false;
            }
        });

        volume_slider_seekbar_01.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener()
        {
            @Override
            public void onProgressChanged(SeekBar s, int progress_value, boolean from_user)
            {
                if ((progress_value >= 0) && (progress_value <= 100))
                {
                    PREF__audio_play_volume_percent = progress_value;
                    try
                    {
                        set_audio_play_volume_percent(PREF__audio_play_volume_percent);
                        na_set_audio_play_volume_percent(PREF__audio_play_volume_percent);
                    }
                    catch (Exception ee)
                    {
                        ee.printStackTrace();
                    }
                    try
                    {
                        SharedPreferences settings_cs2 = PreferenceManager.getDefaultSharedPreferences(
                                getApplicationContext());
                        settings_cs2.edit().putInt("audio_play_volume_percent",
                                                   PREF__audio_play_volume_percent).apply();
                        HelperGeneric.logI(TAG, "pref:set:PREF__audio_play_volume_percent=" + PREF__audio_play_volume_percent);
                    }
                    catch (Exception ee)
                    {
                        ee.printStackTrace();
                        HelperGeneric.logI(TAG, "pref:set:PREF__audio_play_volume_percent:EE:" + ee.getMessage());
                    }
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar)
            {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar)
            {
            }
        });


        box_right_video_add_delay_slider_01 = (View) findViewById(R.id.video_box_right_video_add_delay_slider_01);
        box_right_video_add_delay_slider_01.setVisibility(View.VISIBLE);
        box_right_video_add_delay_slider_01.setAlpha(slider_alpha);


        video_add_delay_slider_seekbar_01.setOnTouchListener(new View.OnTouchListener()
        {
            @Override
            public boolean onTouch(View v, MotionEvent event)
            {
                // HelperGeneric.logI(TAG, "volume_slider_seekbar_01.setOnTouchListener:touch:action:" + event.getAction());

                if (event.getAction() == MotionEvent.ACTION_UP)
                {
                    try
                    {
                        box_right_video_add_delay_slider_01.setAlpha(slider_alpha);
                    }
                    catch (Exception e)
                    {
                        e.printStackTrace();
                        HelperGeneric.logI(TAG, "volume_slider_seekbar_01.setOnTouchListener:touch:001:EE:" + e.getMessage());
                    }
                }
                else if ((event.getAction() == MotionEvent.ACTION_DOWN) ||
                         (event.getAction() == MotionEvent.ACTION_CANCEL))
                {
                    try
                    {
                        box_right_video_add_delay_slider_01.setAlpha(1.0f);
                    }
                    catch (Exception e)
                    {
                        e.printStackTrace();
                        HelperGeneric.logI(TAG, "volume_slider_seekbar_01.setOnTouchListener:touch:001:EE:" + e.getMessage());
                    }
                }
                return false;
            }
        });


        video_add_delay_slider_seekbar_01.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener()
        {
            @Override
            public void onProgressChanged(SeekBar s, int progress_value, boolean from_user)
            {
                if ((progress_value >= 0) && (progress_value <= 100))
                {
                    try
                    {
                        PREF__video_play_delay_ms = progress_value * 5;
                        try
                        {
                            int res = toxav_option_set(tox_friend_by_public_key__wrapper(Callstate.friend_pubkey),
                                                       ToxVars.TOXAV_OPTIONS_OPTION.TOXAV_DECODER_VIDEO_ADD_DELAY_MS.value,
                                                       -PREF__video_play_delay_ms);
                            HelperGeneric.logI(TAG, "play_delay_ms=" + -PREF__video_play_delay_ms + ":res=" + res);
                        }
                        catch (Exception e)
                        {
                            e.printStackTrace();
                            HelperGeneric.logI(TAG, "TOXAV_DECODER_VIDEO_ADD_DELAY_MS:EE:" + e.getMessage());
                        }

                        try
                        {
                            int res = toxav_option_set(tox_friend_by_public_key__wrapper(Callstate.friend_pubkey),
                                                       ToxVars.TOXAV_OPTIONS_OPTION.TOXAV_DECODER_VIDEO_BUFFER_MS.value,
                                                       GLOBAL_AV_BUFFER_MS);
                            HelperGeneric.logI(TAG,
                                  "TOXAV_DECODER_VIDEO_BUFFER_MS:001 set to ms=" + GLOBAL_AV_BUFFER_MS + ":res=" + res);
                        }
                        catch (Exception e)
                        {
                            e.printStackTrace();
                            HelperGeneric.logI(TAG, "TOXAV_DECODER_VIDEO_BUFFER_MS:EE:" + e.getMessage());
                        }

                        video_add_delay_slider_infotext_01.setText(
                                getString(R.string.CallingActivity_23) + " " + PREF__video_play_delay_ms + " ms");

                        SharedPreferences settings_cs1 = PreferenceManager.getDefaultSharedPreferences(
                                getApplicationContext());

                        settings_cs1.edit().putInt(GLOBAL_PLAY_DELAY_SETTING_NAME, PREF__video_play_delay_ms).apply();
                        HelperGeneric.logI(TAG, "pref:set:PREF__video_play_delay_ms=" + PREF__video_play_delay_ms);

                        if (PREF__video_play_delay_ms > 490)
                        {
                        }
                        else if (PREF__video_play_delay_ms < 0)
                        {
                        }
                        else
                        {
                        }
                    }
                    catch (Exception ee)
                    {
                        ee.printStackTrace();
                        HelperGeneric.logI(TAG, "pref:set:PREF__video_play_delay_ms:EE:" + ee.getMessage());
                    }
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar)
            {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar)
            {
            }
        });

        // KHANDAQ (redesign, stage 3b): no full-screen initials any more; the head carries the person, as
        // on iOS (caller_avatar_view stays hidden).

        right_top_text_1 = (TextView) findViewById(R.id.right_top_text_1);
        right_top_text_1b = (TextView) findViewById(R.id.right_top_text_1b);
        right_top_text_2 = (TextView) findViewById(R.id.right_top_text_2);
        right_top_text_3 = (TextView) findViewById(R.id.right_top_text_3);
        right_top_text_4 = (TextView) findViewById(R.id.right_top_text_4);
        right_left_text_1 = (TextView) findViewById(R.id.right_left_text_1);
        call_state_speech = new CallStateSpeech(right_left_text_1, getString(R.string.air_call_connected));
        quality_slider = (DiscreteSlider) findViewById(R.id.quality_slider);
        text_vq_low = (TextView) findViewById(R.id.text_vq_low);
        text_vq_med = (TextView) findViewById(R.id.text_vq_med);
        text_vq_high = (TextView) findViewById(R.id.text_vq_high);

        debug001_text = (TextView) findViewById(R.id.debug001_text);
        debug001_text.setText("VIDEO");
        if (Callstate.audio_call)
        {
            debug001_text.setText("*AUDIO*");
        }

        // ------ only for debugging ------
        debug001_text.setVisibility(View.INVISIBLE);
        // ------ only for debugging ------

        text_vq_low.setOnTouchListener(new View.OnTouchListener()
        {
            @Override
            public boolean onTouch(View v, MotionEvent event)
            {
                if (event.getAction() == MotionEvent.ACTION_UP)
                {
                    try
                    {
                        int max_video_bitrate_ = VIDEO_ENCODER_MAX_BITRATE_LOW;

                        if (PREF__video_cam_resolution == 2)
                        {
                            max_video_bitrate_ = VIDEO_ENCODER_MAX_BITRATE_LOW * 2;
                        }
                        else if (PREF__video_cam_resolution == 1)
                        {
                            max_video_bitrate_ = (int) (VIDEO_ENCODER_MAX_BITRATE_LOW * 1.5);
                        }

                        int res1 = toxav_option_set(tox_friend_by_public_key__wrapper(Callstate.friend_pubkey),
                                                    ToxVars.TOXAV_OPTIONS_OPTION.TOXAV_ENCODER_VIDEO_MAX_BITRATE.value,
                                                    max_video_bitrate_);

                        int res2 = toxav_option_set(tox_friend_by_public_key__wrapper(Callstate.friend_pubkey),
                                                    ToxVars.TOXAV_OPTIONS_OPTION.TOXAV_ENCODER_VIDEO_MIN_BITRATE.value,
                                                    VIDEO_ENCODER_MIN_BITRATE_LOW);

                        int res = toxav_option_set(tox_friend_by_public_key__wrapper(Callstate.friend_pubkey),
                                                   ToxVars.TOXAV_OPTIONS_OPTION.TOXAV_ENCODER_RC_MAX_QUANTIZER.value,
                                                   VIDEO_ENCODER_MAX_QUANTIZER_LOW);
                        if (res != 0)
                        {
                            PREF__video_call_quality = 0;
                            quality_slider.setPosition(PREF__video_call_quality);

                            SharedPreferences settings_cs1 = PreferenceManager.getDefaultSharedPreferences(
                                    getApplicationContext());
                            settings_cs1.edit().putString("video_call_quality", "" + PREF__video_call_quality).apply();
                            applyActiveCallVideoBitrate();
                        }
                    }
                    catch (Exception e)
                    {
                        e.printStackTrace();
                        HelperGeneric.logI(TAG, "text_vq_low:touch:001:EE:" + e.getMessage());
                    }
                }
                return true;
            }
        });

        text_vq_med.setOnTouchListener(new View.OnTouchListener()
        {
            @Override
            public boolean onTouch(View v, MotionEvent event)
            {
                if (event.getAction() == MotionEvent.ACTION_UP)
                {
                    try
                    {
                        int max_video_bitrate_ = VIDEO_ENCODER_MAX_BITRATE_MED;

                        if (PREF__video_cam_resolution == 2)
                        {
                            max_video_bitrate_ = VIDEO_ENCODER_MAX_BITRATE_MED * 2;
                        }
                        else if (PREF__video_cam_resolution == 1)
                        {
                            max_video_bitrate_ = (int) (VIDEO_ENCODER_MAX_BITRATE_MED * 1.5);
                        }

                        int res1 = toxav_option_set(tox_friend_by_public_key__wrapper(Callstate.friend_pubkey),
                                                    ToxVars.TOXAV_OPTIONS_OPTION.TOXAV_ENCODER_VIDEO_MAX_BITRATE.value,
                                                    max_video_bitrate_);

                        int res2 = toxav_option_set(tox_friend_by_public_key__wrapper(Callstate.friend_pubkey),
                                                    ToxVars.TOXAV_OPTIONS_OPTION.TOXAV_ENCODER_VIDEO_MIN_BITRATE.value,
                                                    VIDEO_ENCODER_MIN_BITRATE_MED);

                        int res = toxav_option_set(tox_friend_by_public_key__wrapper(Callstate.friend_pubkey),
                                                   ToxVars.TOXAV_OPTIONS_OPTION.TOXAV_ENCODER_RC_MAX_QUANTIZER.value,
                                                   VIDEO_ENCODER_MAX_QUANTIZER_MED);
                        if (res != 0)
                        {
                            PREF__video_call_quality = 1;
                            quality_slider.setPosition(PREF__video_call_quality);

                            SharedPreferences settings_cs1 = PreferenceManager.getDefaultSharedPreferences(
                                    getApplicationContext());
                            settings_cs1.edit().putString("video_call_quality", "" + PREF__video_call_quality).apply();
                            applyActiveCallVideoBitrate();
                        }
                    }
                    catch (Exception e)
                    {
                        e.printStackTrace();
                        HelperGeneric.logI(TAG, "text_vq_low:touch:001:EE:" + e.getMessage());
                    }
                }
                return true;
            }
        });

        text_vq_high.setOnTouchListener(new View.OnTouchListener()
        {
            @Override
            public boolean onTouch(View v, MotionEvent event)
            {
                if (event.getAction() == MotionEvent.ACTION_UP)
                {
                    try
                    {
                        int max_video_bitrate_ = VIDEO_ENCODER_MAX_BITRATE_HIGH;

                        if (PREF__video_cam_resolution == 2)
                        {
                            max_video_bitrate_ = VIDEO_ENCODER_MAX_BITRATE_HIGH * 2;
                        }
                        else if (PREF__video_cam_resolution == 1)
                        {
                            max_video_bitrate_ = (int) (VIDEO_ENCODER_MAX_BITRATE_HIGH * 1.5);
                        }

                        int res1 = toxav_option_set(tox_friend_by_public_key__wrapper(Callstate.friend_pubkey),
                                                    ToxVars.TOXAV_OPTIONS_OPTION.TOXAV_ENCODER_VIDEO_MAX_BITRATE.value,
                                                    max_video_bitrate_);

                        int res2 = toxav_option_set(tox_friend_by_public_key__wrapper(Callstate.friend_pubkey),
                                                    ToxVars.TOXAV_OPTIONS_OPTION.TOXAV_ENCODER_VIDEO_MIN_BITRATE.value,
                                                    VIDEO_ENCODER_MIN_BITRATE_HIGH);

                        int res = toxav_option_set(tox_friend_by_public_key__wrapper(Callstate.friend_pubkey),
                                                   ToxVars.TOXAV_OPTIONS_OPTION.TOXAV_ENCODER_RC_MAX_QUANTIZER.value,
                                                   VIDEO_ENCODER_MAX_QUANTIZER_HIGH);
                        if (res != 0)
                        {
                            PREF__video_call_quality = 2;
                            quality_slider.setPosition(PREF__video_call_quality);

                            SharedPreferences settings_cs1 = PreferenceManager.getDefaultSharedPreferences(
                                    getApplicationContext());
                            settings_cs1.edit().putString("video_call_quality", "" + PREF__video_call_quality).apply();
                            applyActiveCallVideoBitrate();
                        }
                    }
                    catch (Exception e)
                    {
                        e.printStackTrace();
                        HelperGeneric.logI(TAG, "text_vq_high:touch:001:EE:" + e.getMessage());
                    }
                }
                return true;
            }
        });

        update_bitrates();
        update_fps();
        update_call_time();
        set_video_delay_ms();
        set_audio_play_volume();

        quality_slider.setPosition(PREF__video_call_quality);

        try
        {
            if (!dh._Detect())
            {
                // KHANDAQ (ring-audio fix): do NOT enter MODE_IN_COMMUNICATION / earpiece routing while
                // merely RINGING (accepted_call==0). Bringing up comm-mode + earpiece before answer
                // re-routed the ringtone into the earpiece quietly = the reported "can't hear the ring /
                // sounds like media". The route is applied on answer in on_call_started_actions().
                // Outgoing calls arrive here already accepted (accepted_call==1) -> unchanged behaviour.
                if (Callstate.accepted_call == 1)
                {
                    AudioManager manager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
                    if (Callstate.audio_speaker)
                    {
                        set_speaker_button_icon(true);
                        set_audio_to_loudspeaker(manager);
                    }
                    else
                    {
                        set_speaker_button_icon(false);
                        set_audio_to_ear(manager);
                    }
                    applyCallAudioProcessing(Callstate.audio_speaker);
                }
                else
                {
                    set_speaker_button_icon(Callstate.audio_speaker);
                }
            }
            else
            {
                video_box_speaker_button.setText("Speaker: OFF");
            }
        }
        catch (Exception ignored)
        {
        }

        video_box_speaker_button.setOnTouchListener(new View.OnTouchListener()
        {
            @Override
            public boolean onTouch(View v, MotionEvent event)
            {
                if (event.getAction() != MotionEvent.ACTION_UP)
                {
                    try
                    {
                        if (Callstate.audio_speaker == false)
                        {
                            set_speaker_button_icon(false);
                        }
                        else
                        {
                            set_speaker_button_icon(true);
                        }
                    }
                    catch (Exception e)
                    {
                        e.printStackTrace();
                    }
                }
                else if (event.getAction() == MotionEvent.ACTION_UP)
                {
                    try
                    {
                        if (Callstate.audio_speaker == false)
                        {
                            set_audio_to_loudspeaker(audio_manager_s);
                            set_speaker_button_icon(true);
                            applyCallAudioProcessing(true);
                        }
                        else
                        {
                            set_audio_to_ear(audio_manager_s);
                            set_speaker_button_icon(false);
                            applyCallAudioProcessing(false);
                        }
                    }
                    catch (Exception e)
                    {
                        e.printStackTrace();
                    }
                }
                else
                {
                }
                return true;
            }
        });


        // KHANDAQ (#F2a): loudspeaker toggle in the bottom control row (always reachable in audio
        // calls, unlike the video-overlay speaker button). Reuses the same routing + AEC logic.
        set_audio_speaker_button_icon(Callstate.audio_speaker);
        if (audio_speaker_button != null)
        {
            audio_speaker_button.setOnClickListener(new View.OnClickListener()
            {
                @Override
                public void onClick(View v)
                {
                    try
                    {
                        if (Callstate.audio_speaker == false)
                        {
                            set_audio_to_loudspeaker(audio_manager_s);
                            set_speaker_button_icon(true);
                            set_audio_speaker_button_icon(true);
                            applyCallAudioProcessing(true);
                        }
                        else
                        {
                            set_audio_to_ear(audio_manager_s);
                            set_speaker_button_icon(false);
                            set_audio_speaker_button_icon(false);
                            applyCallAudioProcessing(false);
                        }
                    }
                    catch (Exception e)
                    {
                        e.printStackTrace();
                    }
                }
            });
        }

        try
        {
            video_box_aec_button.setText("AEC: " + get_aec_active());
        }
        catch (Exception e)
        {
        }
        video_box_aec_button.setOnTouchListener(new View.OnTouchListener()
        {
            @Override
            public boolean onTouch(View v, MotionEvent event)
            {
                if (event.getAction() != MotionEvent.ACTION_UP)
                {
                    try
                    {
                        video_box_aec_button.setText("AEC: " + get_aec_active());
                    }
                    catch (Exception e)
                    {
                        e.printStackTrace();
                    }
                }
                else if (event.getAction() == MotionEvent.ACTION_UP)
                {
                    try
                    {
                        set_aec_active(1 - get_aec_active());
                        video_box_aec_button.setText("AEC: " + get_aec_active());
                    }
                    catch (Exception e)
                    {
                        e.printStackTrace();
                    }
                }
                else
                {
                }
                return true;
            }
        });


        // Detect when slider position changes
        quality_slider.setOnDiscreteSliderChangeListener(new DiscreteSlider.OnDiscreteSliderChangeListener()
        {
            @Override
            public void onPositionChanged(int position)
            {
                HelperGeneric.logI(TAG, "setOnDiscreteSliderChangeListener:pos=" + position);
                final int prev_position = PREF__video_call_quality;

                if (prev_position != position)
                {
                    int value = VIDEO_ENCODER_MAX_QUANTIZER_LOW;
                    int value1 = VIDEO_ENCODER_MAX_BITRATE_LOW;
                    int value2 = VIDEO_ENCODER_MIN_BITRATE_LOW;
                    if (position == 1)
                    {
                        value = VIDEO_ENCODER_MAX_QUANTIZER_MED;
                        value1 = VIDEO_ENCODER_MAX_BITRATE_MED;
                        value2 = VIDEO_ENCODER_MIN_BITRATE_MED;
                    }
                    else if (position == 2)
                    {
                        value = VIDEO_ENCODER_MAX_QUANTIZER_HIGH;
                        value1 = VIDEO_ENCODER_MAX_BITRATE_HIGH;
                        value2 = VIDEO_ENCODER_MIN_BITRATE_HIGH;
                    }

                    if (PREF__video_cam_resolution == 2)
                    {
                        value1 = value1 * 2;
                    }
                    else if (PREF__video_cam_resolution == 1)
                    {
                        value1 = (int) (value1 * 1.5);
                    }

                    int res1 = toxav_option_set(tox_friend_by_public_key__wrapper(Callstate.friend_pubkey),
                                                ToxVars.TOXAV_OPTIONS_OPTION.TOXAV_ENCODER_VIDEO_MAX_BITRATE.value,
                                                value1);

                    int res2 = toxav_option_set(tox_friend_by_public_key__wrapper(Callstate.friend_pubkey),
                                                ToxVars.TOXAV_OPTIONS_OPTION.TOXAV_ENCODER_VIDEO_MIN_BITRATE.value,
                                                value2);

                    int res = toxav_option_set(tox_friend_by_public_key__wrapper(Callstate.friend_pubkey),
                                               ToxVars.TOXAV_OPTIONS_OPTION.TOXAV_ENCODER_RC_MAX_QUANTIZER.value,
                                               value);
                    HelperGeneric.logI(TAG, "setOnDiscreteSliderChangeListener:res:" + res);

                    if (res != 0)
                    {
                        PREF__video_call_quality = position;
                        HelperGeneric.logI(TAG, "setOnDiscreteSliderChangeListener:pos_NEW:" + quality_slider.getPosition());

                        SharedPreferences settings_cs1 = PreferenceManager.getDefaultSharedPreferences(
                                getApplicationContext());
                        settings_cs1.edit().putString("video_call_quality", "" + PREF__video_call_quality).apply();
                        applyActiveCallVideoBitrate();
                    }
                    else
                    {
                        Thread t = new Thread()
                        {
                            @Override
                            public void run()
                            {
                                try
                                {
                                    Thread.sleep(100);
                                    // set slide back to prev. position
                                    quality_slider.setPosition(prev_position);
                                    HelperGeneric.logI(TAG, "setOnDiscreteSliderChangeListener:pos_revert:" +
                                               quality_slider.getPosition());
                                }
                                catch (Exception e)
                                {
                                    HelperGeneric.logI(TAG, "setOnDiscreteSliderChangeListener:001:EE:" + e.getMessage());
                                }
                            }
                        };
                        t.start();
                    }
                }
            }
        });

        if (PREF__X_misc_button_enabled)
        {
            misc_button.setVisibility(View.VISIBLE);
            misc_button_pad.setVisibility(View.VISIBLE);

            // White on the lock ground of the call screens, as the other controls.
            Drawable d8 = new IconicsDrawable(this).icon(GoogleMaterial.Icon.gmd_touch_app).backgroundColor(
                    Color.TRANSPARENT).color(AirUi.color(this, R.color.kq_fixed_white)).sizeDp(50);
            misc_button.setImageDrawable(d8);

            misc_button.setOnTouchListener(new View.OnTouchListener()
            {
                @Override
                public boolean onTouch(View v, MotionEvent event)
                {
                    if (event.getAction() != MotionEvent.ACTION_UP)
                    {
                        try
                        {
                            Drawable d1a = new IconicsDrawable(v.getContext()).icon(
                                    GoogleMaterial.Icon.gmd_touch_app).backgroundColor(Color.TRANSPARENT).color(
                                    getResources().getColor(R.color.md_green_600)).sizeDp(50);
                            misc_button.setImageDrawable(d1a);
                        }
                        catch (Exception e)
                        {
                            e.printStackTrace();
                        }
                    }
                    else
                    {
                        try
                        {
                            Drawable d2a = new IconicsDrawable(v.getContext()).icon(
                                    GoogleMaterial.Icon.gmd_touch_app).backgroundColor(Color.TRANSPARENT).color(
                                    AirUi.color(v.getContext(), R.color.kq_fixed_white)).sizeDp(50);
                            misc_button.setImageDrawable(d2a);

                            // send misc. message to friend, and do NOT save to DB
                            // TODO: use new functions to send the message
                            //
                            //MainActivity.send_message_result result = tox_friend_send_message_wrapper(
                            //        tox_friend_by_public_key__wrapper(Callstate.friend_pubkey), 0,
                            //        PREF__X_misc_button_msg);
                            //long res = result.msg_num;
                            //HelperGeneric.logI(TAG, "tox_friend_send_message_wrapper:result=" + res);
                        }
                        catch (Exception e)
                        {
                            e.printStackTrace();
                        }
                    }
                    return true;
                }
            });


        }
        else
        {
            misc_button.setVisibility(View.GONE);
            misc_button_pad.setVisibility(View.GONE);
        }

        // KHANDAQ (redesign, stage 3b): the microphone is a switch read as on or off, and a click, so
        // TalkBack's double tap works it too (the old touch listener acted on raw touches only).
        show_mic_switch();
        mute_button.setOnClickListener(v -> {
            try
            {
                if (trifa_is_MicrophoneMute)
                {
                    audio_manager_s.setMicrophoneMute(false);
                    trifa_is_MicrophoneMute = false;
                }
                else
                {
                    audio_manager_s.setMicrophoneMute(true);
                    trifa_is_MicrophoneMute = true;
                    audio_bar_in_v.setLevel(0);
                }
            }
            catch (Exception e)
            {
                e.printStackTrace();
                HelperGeneric.logI(TAG, "setMicrophoneMute:001:EE:" + e.getMessage());
            }
            show_mic_switch();
        });

        // on startup always use front camera
        active_camera_type = FRONT_CAMERA_USED;

        caller_avatar_view.setVisibility(View.GONE);
        apply_call_controls();
        if (Callstate.accepted_call == 1)
        {
            // HINT: also when starting a call ourselves!!
            stop_ringtone();
            set_calling_audio_mode();
        }
        else
        {
            start_ringtone();
        }

        // KHANDAQ (answerability fix): if we were opened by the notification's "Accept" action, answer now.
        maybeAutoAcceptFromNotification(getIntent());

        // KHANDAQ (modern call screen): strip the legacy TRIfA debug/expert overlays for a clean look.
        hide_legacy_call_debug_ui();

        // KHANDAQ (task 33): Camera turns our camera on in a call that goes with sound alone and off in a video call,
        // a click as the microphone is.
        if (camera_switch_button != null)
        {
            camera_switch_button.setOnClickListener(v -> switch_own_camera());
        }

        // KHANDAQ (redesign v2, C07): the kit's minimise at the start of the top bar: the call goes on in picture in
        // picture, as leaving the screen does; no button where the device has no picture in picture.
        final View minimize = findViewById(R.id.air_call_minimize_button);
        if (minimize != null)
        {
            minimize.setVisibility(canEnterPip() ? View.VISIBLE : View.GONE);
            minimize.setOnClickListener(v -> enterPipIfPossible());
        }

        // KHANDAQ (redesign, stage 3b): Switch camera keeps one glyph and its word (the camera in use shows
        // in the preview), and it is a click, so TalkBack's double tap works it too.
        camera_toggle_button.setOnClickListener(v -> {
            HelperGeneric.logI(TAG, "active_camera_type(8)=" + active_camera_type);
            camera_toggle_button_pressed = true;
            HelperGeneric.logI(TAG, "camera_toggle_button_pressed[press start]=" + camera_toggle_button_pressed);
            final Thread toggle_thread = new Thread()
            {
                @Override
                public void run()
                {
                    try
                    {
                        Thread.sleep(30);
                    }
                    catch (Exception e)
                    {
                        // e.printStackTrace();
                    }
                    toggle_camera();
                    camera_toggle_button_pressed = false;
                    HelperGeneric.logI(TAG, "camera_toggle_button_pressed[press end]=" + camera_toggle_button_pressed);
                }
            };
            toggle_thread.start();
        });

        HelperGeneric.logI(TAG, "start:0001");
        initUI();
        HelperGeneric.logI(TAG, "start:0002");
        initViewParams();
        HelperGeneric.logI(TAG, "start:0003");

        top_text_line_str2 = "";
        top_text_line_str3 = "";
        top_text_line_str4 = "";

        // KHANDAQ (redesign, stage 3b): the head, as on iOS (CallBaseController): the person in the display
        // size, then the state of the call and the link (show_call_link above).
        ViewCompat.setAccessibilityHeading(call_name, true);
        show_person();
        show_call_state();

        // Answer, With video, Decline and End are clicks, so TalkBack's double tap works them too; the old
        // touch listeners acted on raw touches only (Decline on the first touch).
        accept_button.setOnClickListener(v -> {
            HelperGeneric.logI(TAG, "accept_button:click " + Callstate.accepted_call + " " + Callstate.friend_pubkey);
            answer_call(false);
        });
        findViewById(R.id.air_call_answer_video_button).setOnClickListener(v -> {
            HelperGeneric.logI(TAG, "answer_video_button:click " + Callstate.accepted_call);
            answer_call(true);
        });
        decline_button.setOnClickListener(v -> {
            HelperGeneric.logI(TAG, "decline_button_pressed:on_call_ended_actions");
            try
            {
                CallAudioService.stop_me(true);
            }
            catch (Exception e)
            {
                e.printStackTrace();
            }
        });

        HelperGeneric.logI(TAG, "onCreate:99");
    }

    /**
     * KHANDAQ (redesign, stage 3b; stage 5): the window and the bars on the flat ground of a call, dark in both
     * themes as on iOS (AirCallBackdropView), so the bars keep light icons by day and by night. KHANDAQ (redesign
     * v2, C07): the kit's call ground (call-ground).
     */
    @SuppressWarnings("deprecation")
    private void style_call_window()
    {
        final int ground = AirUi.color(this, R.color.kq_call_ground);
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(ground));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
        {
            // In immersive mode a phone with a cutout letterboxes the window below it, and that strip
            // stayed black over the theme ground. The window reaches the short edge. KHANDAQ (calls stage,
            // 26.11): the other person's picture runs under the cutout too (full bleed, R1), and the header
            // and the controls keep inside the safe edges (AirCallStageController).
            final WindowManager.LayoutParams attrs = getWindow().getAttributes();
            attrs.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(attrs);
        }
        getWindow().setStatusBarColor(ground);
        getWindow().setNavigationBarColor(ground);
        final WindowInsetsControllerCompat bars = WindowCompat.getInsetsController(getWindow(),
                                                                                   getWindow().getDecorView());
        bars.setAppearanceLightStatusBars(false);
        bars.setAppearanceLightNavigationBars(false);
    }

    /**
     * KHANDAQ (task 18; SEC-05; S2; docs/DESIGN-spaces.md 9.4): the person of the call as the screen may show them
     * now: their name and photo, or the screen's word for them without either where the level keeps them to the call
     * (SpaceCalls.screenHidesCaller, SpaceCalls.screenWord), "Incoming call" for theirs and "Khandaq" for ours: in
     * the second space any call at No sender name and at Off; in the main space at those levels a call that came in,
     * while the screen stands over a lock, the phone's or the app's. Again as the screen comes back, as its window has
     * the focus again and as the phone's lock goes: the person shows once the lock has gone from over the screen, and
     * goes as one comes over it.
     */
    private void show_person()
    {
        if (call_name == null)
        {
            return;
        }
        person_hidden = SpaceCalls.screenHidesCaller(this, SpaceCalls.overLock(this));
        // KHANDAQ: never show the pubkey sentinel "-1" as the caller name (it comes into the name field
        // when the friend isn't resolved yet: the reported "-1" at the top). Fall back to a localized title.
        // KHANDAQ (S2): a person kept to the call goes by the screen's word for them (call_person_name).
        top_text_line_str1 = person_hidden ? call_person_name()
                             : ("-1".equals(Callstate.friend_alias_name) || Callstate.friend_alias_name == null
                                || Callstate.friend_alias_name.trim().isEmpty())
                               ? getString(R.string.notification_incoming_call_title)
                               : Callstate.friend_alias_name;
        update_top_text_line();
        call_name.setText(call_person_name());
        if (call_stage != null)
        {
            call_stage.setPerson(person_hidden ? "" : call_person_name(),
                                 person_hidden ? null : Callstate.friend_pubkey);
        }
    }

    /** The person of the call: the name the app shows for them, else the start of their key. */
    private String call_person_name()
    {
        if (person_hidden)
        {
            // KHANDAQ (task 18; SEC-05; S2; docs/DESIGN-spaces.md 9.4): the person kept to the call (show_person), by
            // the screen's word for them: "Incoming call" for theirs, "Khandaq" for ours.
            return getString(SpaceCalls.screenWord(HelperCall.callCameIn()));
        }
        final String key = Callstate.friend_pubkey;
        final boolean knownKey = (key != null) && !key.trim().isEmpty() && !"-1".equals(key);
        String name = knownKey ? HelperFriend.resolve_name_for_pubkey(key, "") : "";
        name = (name == null) ? "" : name.trim();
        if (name.isEmpty() && (Callstate.friend_alias_name != null) && !"-1".equals(Callstate.friend_alias_name))
        {
            name = Callstate.friend_alias_name.trim();
        }
        if (name.isEmpty() && knownKey)
        {
            name = key.trim().substring(0, Math.min(8, key.trim().length()));
        }
        return name;
    }

    /**
     * KHANDAQ (redesign, stage 3b): the controls of the moment, each in its column with its word under it
     * (design/DESIGN.md, "Files, voice and calls on the phone"). While a call rings: Decline, With video and Answer
     * (KHANDAQ, redesign v2, C07: With video on every incoming call, as the kit and iOS have it; on a call that came
     * with sound alone it answers and then turns our camera on, task 33).
     * Once answered, and while ours calls: Microphone, Speaker, Switch camera (a video call only) and End.
     * Decline and End are one button, at the start while it rings and at the end on a call, as on iOS.
     */
    private void apply_call_controls()
    {
        final boolean ringing = (Callstate.accepted_call != 1);
        show_control(R.id.air_call_answer_column, accept_button, ringing);
        show_control(R.id.air_call_video_column, findViewById(R.id.air_call_answer_video_button), ringing);
        show_control(R.id.air_call_mic_column, mute_button, !ringing);
        show_control(R.id.air_call_speaker_column, audio_speaker_button, !ringing);
        show_control(R.id.air_call_camera_switch_column, camera_switch_button, AirCallStage.cameraSwitchShown(ringing));
        show_camera_switch();
        // Flip (task 58): only where the device has a camera on each side; with one side there is none to turn to.
        final boolean flip = !ringing && !Callstate.audio_call && CameraWrapper.cameraEachSide();
        show_control(R.id.air_call_camera_column, camera_toggle_button, flip);
        // The expert button keeps its own visibility (PREF__X_misc_button_enabled); never while it rings.
        final View misc = findViewById(R.id.air_call_misc_column);
        if (misc != null)
        {
            misc.setVisibility(
                    (!ringing && PREF__X_misc_button_enabled) ? View.VISIBLE : View.GONE);
        }

        final ViewGroup row = findViewById(R.id.bottom);
        final View declineColumn = findViewById(R.id.air_call_decline_column);
        if ((row != null) && (declineColumn != null))
        {
            final int place = ringing ? 0 : row.getChildCount() - 1;
            if (row.indexOfChild(declineColumn) != place)
            {
                row.removeView(declineColumn);
                row.addView(declineColumn, ringing ? 0 : row.getChildCount());
            }
        }
        // KHANDAQ (redesign v2, C07): the circles, paddings and columns of the row follow the state (call stage).
        if (call_stage != null)
        {
            call_stage.setRinging(ringing);
        }
        final int word = ringing ? R.string.air_call_decline : R.string.air_call_end;
        if (decline_button != null)
        {
            decline_button.setContentDescription(getString(word));
        }
        if (call_decline_label != null)
        {
            call_decline_label.setText(word);
        }
    }

    private void show_control(final int columnId, final View button, final boolean shown)
    {
        final View column = findViewById(columnId);
        if (column != null)
        {
            column.setVisibility(shown ? View.VISIBLE : View.GONE);
        }
        if (shown && (button != null))
        {
            button.setVisibility(View.VISIBLE);
        }
    }

    /**
     * KHANDAQ (task 33): the camera switch, as on iOS (CallButton .video): while our camera is on, the camera glyph on
     * the white fill; off, the camera struck through, as the muted microphone is; and "on" or "off" to TalkBack.
     */
    private void show_camera_switch()
    {
        if (camera_switch_button == null)
        {
            return;
        }
        final boolean on = !Callstate.audio_call;
        camera_switch_button.setImageResource(on ? R.drawable.kq_ic_video : R.drawable.air_call_ic_video_off);
        camera_switch_button.setActivated(on);
        ViewCompat.setStateDescription(camera_switch_button,
                                       getString(on ? R.string.air_call_camera_on : R.string.air_call_camera_off));
    }

    /**
     * KHANDAQ (task 33): Camera pressed. In a call that goes with sound alone on our side (an audio call, a video call
     * answered with Answer, a camera turned off) our picture starts: the camera is asked for if it was not allowed, toxav
     * sends our video from now on at the call's rate, and the camera opens into its box with Flip beside it, as in a
     * video call. In a video call our picture stops: toxav sends no video (the other side sees our tile), the camera
     * is let go and the call goes on with sound alone. Their picture is theirs to send either way.
     */
    private void switch_own_camera()
    {
        if ((Callstate.state == 0) || (Callstate.accepted_call != 1))
        {
            return;
        }
        if (!Callstate.audio_call)
        {
            own_camera_off();
            return;
        }
        if (HelperCall.hasCameraPermission(this))
        {
            own_camera_on();
            return;
        }
        pendingCallPermissionAction = this::own_camera_on;
        HelperCall.requestCallPermissions(this, false);
    }

    /** Task 33: our picture starts in the middle of a call (switch_own_camera); refused the camera, it says why. */
    private void own_camera_on()
    {
        if ((Callstate.state == 0) || (Callstate.accepted_call != 1) || !Callstate.audio_call)
        {
            return;
        }
        if (!HelperCall.hasCameraPermission(this))
        {
            dismiss_call_explanation();
            call_explanation = HelperCall.explainMissingPermission(this, false, null);
            return;
        }
        final long fn = tox_friend_by_public_key__wrapper(Callstate.friend_pubkey);
        HelperGeneric.applyGlobalVideoBitrateFromPrefs(this);
        // -1 leaves the sound as it is. 0 and then the call's rate turn the video capability on from any start
        // (AirCallStage.cameraOnRates); the last one must take.
        int taken = 0;
        for (final long rate : AirCallStage.cameraOnRates(Callstate.video_bitrate))
        {
            taken = (fn < 0) ? 0 : toxav_bit_rate_set(fn, -1, rate);
        }
        if (taken != 1)
        {
            HelperGeneric.logI(TAG, "own_camera_on:toxav refused the video rate");
            return;
        }
        Callstate.audio_call = false;
        Callstate.my_video_enabled = 1;
        Callstate.camera_opened = false;
        toggle_cam_preview(true, false);
        apply_call_controls();
        scheduleCameraOpen();
    }

    /** Task 33: our picture stops in the middle of a call (switch_own_camera); the call goes on with sound alone. */
    private void own_camera_off()
    {
        final long fn = tox_friend_by_public_key__wrapper(Callstate.friend_pubkey);
        if ((fn >= 0) && !Callstate.our_video_paused)
        {
            // A rate of 0 takes the video capability off a call whose camera was on (cameraOnRates left it on). A
            // video the screen out of sight paused had its rate of 0 then (pause_our_video), and a second one could
            // turn the capability on again, as toxav flips it (AirCallStage.givesVideoRate).
            toxav_bit_rate_set(fn, -1, 0);
        }
        Callstate.our_video_paused = false;
        Callstate.audio_call = true;
        pendingCameraOpen = false;
        try
        {
            CameraWrapper.getInstance().doStopCamera();
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "own_camera_off:EE:" + e.getMessage());
        }
        Callstate.camera_opened = false;
        if (video_box_self_preview_01 != null)
        {
            video_box_self_preview_01.setVisibility(
                    AirCallStage.ownBoxUp(Callstate.audio_call, Callstate.camera_opened, pendingCameraOpen)
                    ? View.VISIBLE : View.GONE);
        }
        toggle_cam_preview(false, false);
        apply_call_controls();
    }

    /** KHANDAQ (task 33): they stopped their video (AirCallStage.theySendVideo); any thread. */
    static void clear_their_picture()
    {
        post_to_call_screen(() -> {
            if (mContentView != null)
            {
                mContentView.clearStagePicture();
            }
        });
    }

    /** The microphone switch: its glyph, its fill while it is off (muted), and "on" or "off" to TalkBack. */
    private void show_mic_switch()
    {
        if (mute_button == null)
        {
            return;
        }
        final boolean off = trifa_is_MicrophoneMute;
        mute_button.setImageResource(off ? R.drawable.air_call_ic_mic_off : R.drawable.kq_ic_mic);
        mute_button.setActivated(off);
        ViewCompat.setStateDescription(mute_button, getString(off ? R.string.air_call_mic_off : R.string.air_call_mic_on));
    }

    /**
     * The microphone switch from outside the screen (the mute action of the ongoing call notification,
     * CallAudioService.do_mute): posted to the screen when it is up.
     */
    static void show_mic_switch_from_outside()
    {
        final CallingActivity activity = ca;
        if (activity != null)
        {
            activity.runOnUiThread(activity::show_mic_switch);
        }
    }

    /**
     * KHANDAQ (redesign, stage 3b): the state of the call under the name, as on iOS (CallBaseController.setInfo):
     * "Incoming call" while it rings, "Calling" while ours waits for an answer, then the timer in tabular
     * figures ("4:12", as the call entry in the transcript says it).
     */
    void show_call_state()
    {
        final TextView state = right_left_text_1;
        if (state == null)
        {
            return;
        }
        final boolean timer = (Callstate.accepted_call == 1) && (Callstate.call_start_timestamp != -1);
        final String text;
        if (timer)
        {
            final long seconds = (System.currentTimeMillis() - Callstate.call_start_timestamp) / 1000L;
            text = AirUi.localDigits(this, HelperCall.callDuration(seconds));
        }
        else
        {
            text = getString((Callstate.accepted_call == 1) ? R.string.air_call_calling : R.string.air_call_incoming);
        }
        show_call_state_face(timer);
        // KHANDAQ (accessibility A-16): told before the line shows it, so "Connected" goes out as the timer comes.
        if (call_state_speech != null)
        {
            call_state_speech.state(timer);
        }
        if (!text.contentEquals(state.getText()))
        {
            state.setText(text);
        }
    }

    /**
     * The timer with tabular figures, so its width does not jump. KHANDAQ (redesign v2, C07): the timer and the
     * words keep the type and the ink the call stage gives the state (the kit's .km-audio span: the same size and
     * call-ink-2 for both); this changed them to the heading or the body size in white.
     */
    private void show_call_state_face(final boolean timer)
    {
        if ((right_left_text_1 == null) || (timer == call_state_is_timer))
        {
            return;
        }
        call_state_is_timer = timer;
        right_left_text_1.setFontFeatureSettings(timer ? "tnum" : null);
    }

    /** "Call ended" under the name, and said to TalkBack, as the screen goes (iOS: prepareForRemoval). */
    private void show_call_ended()
    {
        try
        {
            if (right_left_text_1 == null)
            {
                return;
            }
            show_call_state_face(false);
            // KHANDAQ (accessibility A-16): "Connected" ends first, so the line says "Call ended" alone and once.
            if (call_state_speech != null)
            {
                call_state_speech.end();
            }
            final String ended = getString(R.string.air_call_ended);
            right_left_text_1.setText(ended);
            right_left_text_1.announceForAccessibility(ended);
        }
        catch (Exception e)
        {
            Log.w(TAG, "show_call_ended:EE:" + e.getMessage());
        }
    }

    /**
     * KHANDAQ (redesign, stage 3b): the link to the person under the state, with its mark, as on iOS
     * (AirCallText.line): direct over UDP, through a relay over TCP, none otherwise.
     */
    private void show_call_link(final int conn_status)
    {
        final AirConversationModel.LinkState link;
        final int words;
        if (conn_status == ToxVars.TOX_CONNECTION.TOX_CONNECTION_UDP.value)
        {
            link = AirConversationModel.LinkState.DIRECT;
            words = R.string.air_call_line_direct;
        }
        else if (conn_status == ToxVars.TOX_CONNECTION.TOX_CONNECTION_TCP.value)
        {
            link = AirConversationModel.LinkState.RELAY;
            words = R.string.air_call_line_relay;
        }
        else
        {
            link = AirConversationModel.LinkState.NONE;
            words = R.string.air_call_line_none;
        }
        if (call_link_mark != null)
        {
            call_link_mark.setState(link);
        }
        if (call_link_text != null)
        {
            call_link_text.setText(words);
            // KHANDAQ (redesign v2, C07): the words in the colour of the mark, as the kit writes the link.
            if (call_link_mark != null)
            {
                call_link_text.setTextColor(call_link_mark.color());
            }
        }
    }

    /**
     * KHANDAQ (redesign, stage 3b): Answer and With video, as on iOS (CallCoordinator.answerCall). The
     * microphone comes first: granted, the call is answered; never asked, the system asks and the answer
     * waits for it; refused, the call is declined and the reason said once (onRequestPermissionsResult).
     * With video also asks for the camera; without it the call is answered with sound alone and the reason
     * said over the call (performIncomingCallAcceptance).
     */
    private void answer_call(final boolean withVideo)
    {
        if ((Callstate.accepted_call == 1) || explaining_call_end)
        {
            return;
        }
        answer_with_video = withVideo && !Callstate.audio_call;
        camera_after_answer = withVideo && Callstate.audio_call;
        final boolean audioOnly = !answer_with_video;
        if (HelperCall.hasRequiredCallPermissions(this, audioOnly))
        {
            performIncomingCallAcceptance();
            return;
        }
        pendingCallPermissionAction = this::performIncomingCallAcceptance;
        HelperCall.requestCallPermissions(this, audioOnly);
    }

    /**
     * KHANDAQ (redesign, stage 3b): a call never goes on without audio (design/DESIGN.md, "Access is asked
     * before a call, never assumed"). It is declined, or ended if it was already up, and the reason is said
     * once over this screen with the app's settings one tap away; the screen closes with the dialog, as iOS
     * declines and then explains (CallCoordinator.answerCall).
     */
    private void end_call_without_microphone()
    {
        pendingCallPermissionAction = null;
        final boolean explain = !explaining_call_end;
        // Set before the call ends, so close_calling_activity leaves the screen to the dialog.
        explaining_call_end = true;
        // KHANDAQ (CALL-04, task 53): the explanation stays on this screen, never in picture in picture.
        update_call_picture();
        try
        {
            CallAudioService.stop_me(true);
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
        show_call_ended();
        set_call_controls_enabled(false);
        if (!explain)
        {
            return;
        }
        dismiss_call_explanation();
        try
        {
            final AlertDialog dialog = HelperCall.explainMissingPermission(this, true, null);
            call_explanation = dialog;
            dialog.setOnDismissListener(shown -> {
                call_explanation = null;
                explaining_call_end = false;
                if (!isFinishing())
                {
                    finish();
                }
            });
        }
        catch (Exception e)
        {
            // The window is gone (the screen is going): nothing to explain over, so it simply closes.
            Log.w(TAG, "end_call_without_microphone:EE:" + e.getMessage());
            call_explanation = null;
            explaining_call_end = false;
            if (!isFinishing())
            {
                finish();
            }
        }
    }

    /** The controls stay where they are under the explanation, but nothing on them answers any more. */
    private void set_call_controls_enabled(final boolean enabled)
    {
        final ViewGroup row = findViewById(R.id.bottom);
        if (row == null)
        {
            return;
        }
        for (int i = 0; i < row.getChildCount(); i++)
        {
            final View column = row.getChildAt(i);
            column.setEnabled(enabled);
            if (column instanceof ViewGroup)
            {
                final ViewGroup group = (ViewGroup) column;
                for (int j = 0; j < group.getChildCount(); j++)
                {
                    group.getChildAt(j).setEnabled(enabled);
                }
            }
        }
    }

    private void dismiss_call_explanation()
    {
        final AlertDialog dialog = call_explanation;
        call_explanation = null;
        if (dialog != null)
        {
            dialog.setOnDismissListener(null);
            try
            {
                dialog.dismiss();
            }
            catch (Exception e)
            {
                Log.w(TAG, "dismiss_call_explanation:EE:" + e.getMessage());
            }
        }
    }

    private void ensureCallPermissions(final Runnable onGranted)
    {
        if (HelperCall.hasRequiredCallPermissions(this, Callstate.audio_call))
        {
            if (onGranted != null)
            {
                onGranted.run();
            }

            return;
        }

        pendingCallPermissionAction = onGranted;
        HelperCall.requestCallPermissions(this, Callstate.audio_call);
    }

    private void performIncomingCallAcceptance()
    {
        HelperGeneric.logI(TAG, "answer button pressed");
        HelperGeneric.logI(TAG, "accept_button:onTouch:004 " + Callstate.audio_call);

        if ((Callstate.accepted_call == 1) || (Callstate.state == 0))
        {
            return;
        }
        // KHANDAQ (redesign, stage 3b): never connect a call without audio. The ways here ask for the
        // microphone first; this holds for any way that comes without it.
        if (!HelperCall.hasMicrophonePermission(this))
        {
            end_call_without_microphone();
            return;
        }
        // A video call goes with video when With video was pressed and the camera may be used. Otherwise it
        // is answered with sound alone and becomes an audio call here, as ours does when it goes without
        // video (MessageListActivity): no camera, their video is not shown, the sound goes to the earpiece.
        final boolean videoCall = !Callstate.audio_call;
        final boolean withVideo = videoCall && answer_with_video && HelperCall.hasCameraPermission(this);
        final boolean cameraRefused = videoCall && answer_with_video && !withVideo;

        if (!withVideo)
        {
            int res1 = toxav_answer(tox_friend_by_public_key__wrapper(Callstate.friend_pubkey),
                                    GLOBAL_AUDIO_BITRATE, 0);

            HelperGeneric.logI(TAG, "accept_button:onTouch:004:001" + res1);
            if (res1 != 1)
            {
                HelperGeneric.logI(TAG, "accept_button:onTouch:004:002");
                return;
            }
            Callstate.tox_call_state = ToxVars.TOXAV_FRIEND_CALL_STATE.TOXAV_FRIEND_CALL_STATE_SENDING_A.value;
            HelperGeneric.logI(TAG, "accept_button:onTouch:004:003");
            if (videoCall)
            {
                Callstate.audio_call = true;
                Callstate.audio_speaker = false;
                set_audio_speaker_button_icon(false);
            }
        }
        else
        {
            int res2 = toxav_answer(tox_friend_by_public_key__wrapper(Callstate.friend_pubkey),
                                    GLOBAL_AUDIO_BITRATE, GLOBAL_VIDEO_BITRATE);
            HelperGeneric.logI(TAG, "accept_button:onTouch:004:011: " + res2);

            if (res2 != 1)
            {
                HelperGeneric.logI(TAG, "accept_button:onTouch:004:012");
                return;
            }

            Callstate.tox_call_state = ToxVars.TOXAV_FRIEND_CALL_STATE.TOXAV_FRIEND_CALL_STATE_SENDING_V.value;
            HelperGeneric.logI(TAG, "accept_button:onTouch:004:014");
        }

        Callstate.accepted_call = 1;
        HelperGeneric.logI(TAG, "accept_button:onTouch:005");

        caller_avatar_view.setVisibility(View.GONE);

        Callstate.call_start_timestamp = System.currentTimeMillis();
        String a = "" +
                   (int) ((Callstate.call_start_timestamp - Callstate.call_init_timestamp) / 1000) +
                   "s";
        top_text_line_str2 = a;
        update_top_text_line();
        apply_call_controls();
        show_call_state();

        HelperGeneric.logI(TAG, "on_call_started_actions:01");
        on_call_started_actions();
        HelperGeneric.logI(TAG, "accept_button:onTouch:006");

        if (Callstate.audio_call)
        {
            HelperGeneric.logI(TAG, "accept_button:onTouch:006 " + Callstate.audio_call);

            toggle_osd_view_including_cam_preview(!Callstate.audio_call);
        }

        if (!Callstate.audio_call)
        {
            scheduleCameraOpen();
        }

        if (cameraRefused)
        {
            // As on iOS: answered with sound, and the reason said over the call with the settings at hand.
            dismiss_call_explanation();
            call_explanation = HelperCall.explainMissingPermission(this, false, null);
        }

        // KHANDAQ (redesign v2, C07): With video on a call that came with sound alone: our camera on now, the way
        // Camera turns it on in the middle of a call (the camera asked for if it was not allowed, refused it says why).
        if (camera_after_answer)
        {
            camera_after_answer = false;
            switch_own_camera();
        }
    }

    // KHANDAQ (modern call screen): render the speaker toggle as a clean white volume icon instead of the
    // old "Speaker: ON/OFF" blue text box, matching the round call-control buttons.
    private void set_speaker_button_icon(boolean speakerOn)
    {
        try
        {
            if (video_box_speaker_button == null)
            {
                return;
            }
            video_box_speaker_button.setText("");
            Drawable ic = new IconicsDrawable(this).icon(
                    speakerOn ? GoogleMaterial.Icon.gmd_volume_up : GoogleMaterial.Icon.gmd_volume_off).color(
                    android.graphics.Color.WHITE).sizeDp(26);
            video_box_speaker_button.setCompoundDrawablesWithIntrinsicBounds(null, ic, null, null);
            video_box_speaker_button.setCompoundDrawablePadding(0);
        }
        catch (Throwable ignored)
        {
        }
    }

    // KHANDAQ (#F2a, redesign stage 3b): the loudspeaker switch of the bottom row, filled while the speaker is
    // on, and read as on or off to TalkBack.
    private void set_audio_speaker_button_icon(boolean speakerOn)
    {
        try
        {
            if (audio_speaker_button == null)
            {
                return;
            }
            audio_speaker_button.setActivated(speakerOn);
            ViewCompat.setStateDescription(audio_speaker_button, getString(
                    speakerOn ? R.string.air_call_speaker_on : R.string.air_call_speaker_off));
        }
        catch (Throwable ignored)
        {
        }
    }

    // KHANDAQ (modern call screen): hide the legacy TRIfA debug/expert overlays so end users see a clean
    // call screen (avatar + name + call controls) instead of the old "Video Quality low/high" slider,
    // bitrate/fps stats, volume & video-delay sliders, the "- AEC -" toggle and the VU meters. Views keep
    // their ids/listeners (just hidden), so nothing in the toxav wiring breaks.
    private void hide_legacy_call_debug_ui()
    {
        final int[] legacy_ids = {
                R.id.quality_slider_container,
                R.id.video_box_right_top_01,
                R.id.video_box_right_volumeslider_01,
                R.id.video_box_right_video_add_delay_slider_01,
                R.id.video_box_aec,
                R.id.audio_bar_in_v,
                R.id.audio_bar_out_v,
                // KHANDAQ (#246): the legacy floating speaker toggle. The bottom control row has carried
                // a speaker button since #F2a, so this one is a second copy of the same control — and on
                // an audio call (dark screen, no avatar covering it) it sits there as a big blue disc.
                R.id.video_speaker_aec,
        };
        for (int id : legacy_ids)
        {
            try
            {
                View v = findViewById(id);
                if (v != null)
                {
                    v.setVisibility(View.GONE);
                }
            }
            catch (Exception ignored)
            {
            }
        }
    }

    // KHANDAQ (answerability fix): the notification "Accept" action opens this Activity with an extra;
    // auto-answer once the screen is wired up. Handles both a fresh onCreate and a re-delivered intent
    // (onNewIntent) when the call screen was already showing.
    private void maybeAutoAcceptFromNotification(Intent intent)
    {
        try
        {
            if (intent == null
                    || !intent.getBooleanExtra(org.khandaq.messenger.HelperCallNotification.EXTRA_ACCEPT_NOW, false)
                    || Callstate.accepted_call == 1)
            {
                return;
            }
            intent.removeExtra(org.khandaq.messenger.HelperCallNotification.EXTRA_ACCEPT_NOW);
            new Handler(getMainLooper()).post(new Runnable()
            {
                @Override
                public void run()
                {
                    try
                    {
                        if (Callstate.accepted_call != 1)
                        {
                            // KHANDAQ (redesign, stage 3b): the notification's Answer takes the call as it
                            // came, a video call with video, through the same access checks as the screen.
                            answer_call(true);
                        }
                    }
                    catch (Exception e)
                    {
                        e.printStackTrace();
                    }
                }
            });
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
    }

    @Override
    protected void onNewIntent(Intent intent)
    {
        super.onNewIntent(intent);
        setIntent(intent);
        // KHANDAQ (redesign, stage 3b): a new call that comes while this screen still says why the last one
        // could not go on gets a screen of its own, built for it as a new one would be.
        if (explaining_call_end && (Callstate.state != 0))
        {
            explaining_call_end = false;
            dismiss_call_explanation();
            recreate();
            return;
        }
        maybeAutoAcceptFromNotification(intent);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults)
    {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);

        if (requestCode != HelperCall.REQUEST_CALL_PERMISSIONS)
        {
            return;
        }

        final Runnable action = pendingCallPermissionAction;
        pendingCallPermissionAction = null;

        // KHANDAQ (redesign, stage 3b): the call may have ended while the system asked (the other side hung
        // up); there is nothing left to answer or to explain.
        if (isFinishing() || (Callstate.state == 0))
        {
            return;
        }

        // Refused (or refused before, so the system did not ask again): a call without audio does not go
        // on. It is declined, or ended, and the reason said once with the way to the settings; this used to
        // be a toast.
        if (!HelperCall.hasMicrophonePermission(this))
        {
            end_call_without_microphone();
            return;
        }

        if (action != null)
        {
            action.run();
            return;
        }

        scheduleCameraOpen();
    }

    void onCameraSurfaceReady()
    {
        openCameraOnUiThreadIfSurfaceReady();
    }

    /**
     * KHANDAQ (calls stage, 26.11): your camera's frame and the turn its preview takes, from CameraWrapper on any
     * thread; your own picture takes the frame's aspect as it shows (R2).
     */
    static void on_camera_frame_shown(final int width, final int height, final int orientation)
    {
        final Handler handler = callactivity_handler_s;
        if (handler == null)
        {
            return;
        }
        final int[] shown = AirCallStage.shownFrame(width, height, orientation);
        handler.post(() -> {
            if (call_stage != null)
            {
                call_stage.onCameraFrame(shown[0], shown[1]);
            }
        });
    }

    private void scheduleCameraOpen()
    {
        if (Callstate.audio_call)
        {
            Callstate.camera_opened = true;
            return;
        }

        if (!HelperCall.hasCameraPermission(this))
        {
            Callstate.camera_opened = true;
            return;
        }

        pendingCameraOpen = true;
        openCameraOnUiThreadIfSurfaceReady();
    }

    private void openCameraOnUiThreadIfSurfaceReady()
    {
        runOnUiThread(new Runnable()
        {
            @Override
            public void run()
            {
                if (!pendingCameraOpen || Callstate.audio_call)
                {
                    return;
                }

                // KHANDAQ (task 58): the screen coming back asks twice (onStart, onResume), picture in picture
                // ending asks too: a camera that shows stays. Opened over, the camera held was taken away or the new
                // one refused, and the new one never got its preview (doStartPreview).
                if (CameraWrapper.getInstance().isRunning())
                {
                    pendingCameraOpen = false;
                    return;
                }

                if (cameraSurfacePreview == null)
                {
                    return;
                }

                // KHANDAQ (calls, 27.11): the box is up before the camera opens (AirCallStage.ownBoxUp), or its
                // TextureView is never drawn and never makes the texture the camera waits for.
                if ((video_box_self_preview_01 != null) && (video_box_self_preview_01.getVisibility() != View.VISIBLE))
                {
                    video_box_self_preview_01.setVisibility(View.VISIBLE);
                }

                // KHANDAQ (calls stage, 26.11): the preview goes into a TextureView; it is ready once its
                // texture is (onSurfaceTextureAvailable calls onCameraSurfaceReady).
                if (cameraSurfacePreview.getPreviewTexture() == null)
                {
                    return;
                }

                try
                {
                    // KHANDAQ (task 58): the camera of the call as Flip left it, the front one as a call starts
                    // (onCreate); the one that opened says which it is, since the camera asked for may not open.
                    CameraWrapper.camera_preview_size2 = null;
                    CameraWrapper.getInstance().doOpenCamera(CallingActivity.this,
                                                             active_camera_type != BACK_CAMERA_USED);
                    active_camera_type = CameraWrapper.frontOpen() ? FRONT_CAMERA_USED : BACK_CAMERA_USED;
                    pendingCameraOpen = false;
                }
                catch (Exception e)
                {
                    HelperGeneric.logI(TAG, "openCameraOnUiThreadIfSurfaceReady:EE:" + e.getMessage());
                    Callstate.camera_opened = true;
                    pendingCameraOpen = false;
                }
            }
        });
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus)
    {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus)
        {
            hideSystemUI();
            // KHANDAQ (SEC-05): the focus is back, as after the phone's lock asked for its PIN over the screen.
            show_person();
        }
    }

    private void hideSystemUI()
    {
        // Enables regular immersive mode.
        // For "lean back" mode, remove SYSTEM_UI_FLAG_IMMERSIVE.
        // Or for "sticky immersive," replace it with SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        View decorView = getWindow().getDecorView();
        // KHANDAQ (redesign, stage 3b): the bars that slide in over the theme ground keep dark icons in the
        // light theme; these flags would otherwise clear what style_call_window set.
        final int lightBars = HelperGeneric.is_nightmode_active(this) ? 0
                              : (View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        decorView.setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                                        // Set the content to appear under the system bars so that the
                                        // content doesn't resize when the system bars hide and show.
                                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE |
                                        View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION |
                                        View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                                        // Hide the nav bar and status bar
                                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_FULLSCREEN
                                        | lightBars);
    }

    // Shows the system bars by removing all the flags
    // except for the ones that make the content appear under the system bars.
    private void showSystemUI()
    {
        View decorView = getWindow().getDecorView();
        decorView.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION |
                                        View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
    }

    void update_call_audio_bars()
    {
        try
        {
            if (trifa_is_MicrophoneMute == false)
            {
                audio_bar_in_v.setLevel(get_vu_in() / 90.0f);
            }
            audio_bar_out_v.setLevel(get_vu_out() / 140.0f);
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
    }

    public static void set_min_and_max_video_bitrate()
    {
        try
        {
            // KHANDAQ (calls, F3 and task 55 of docs/DESIGN-call-quality.md): the encoder climbs to the ceiling of
            // Camera quality at most, 2000 kbit/s for HD and 4000 for Full HD, as on iOS; it reached the quality's top
            // times 1.5 or 2 before F3, then 1200 whatever the camera.
            int value1 = CameraQuality.ceilingKbps(context_s);
            int value2 = VIDEO_ENCODER_MIN_BITRATE_LOW;

            if (PREF__video_call_quality == 1)
            {
                value2 = VIDEO_ENCODER_MIN_BITRATE_MED;
            }
            else if (PREF__video_call_quality == 2)
            {
                value2 = VIDEO_ENCODER_MIN_BITRATE_HIGH;
            }

            // KHANDAQ (calls, 27.11): the network's ceiling holds the encoder too, not only the rate a call starts
            // at; toxav climbed to the quality's top (4500 kbit/s) on a mobile link as well.
            value1 = Math.max(value2, HelperGeneric.applyNetworkVideoBitrateCap(context_s, value1));

            int res = toxav_option_set(tox_friend_by_public_key__wrapper(Callstate.friend_pubkey),
                                       ToxVars.TOXAV_OPTIONS_OPTION.TOXAV_ENCODER_VIDEO_MAX_BITRATE.value, value1);
            HelperGeneric.logI(TAG, "max_v_birate_set:res=" + res);

            int res2 = toxav_option_set(tox_friend_by_public_key__wrapper(Callstate.friend_pubkey),
                                        ToxVars.TOXAV_OPTIONS_OPTION.TOXAV_ENCODER_VIDEO_MIN_BITRATE.value, value2);
            HelperGeneric.logI(TAG, "min_v_birate_set:res=" + res2);
        }
        catch (Exception e)
        {
            e.printStackTrace();
            HelperGeneric.logI(TAG, "min_and_max_v_birate_set:EE:" + e.getMessage());
        }
    }

    public static void close_calling_activity()
    {
        HelperGeneric.logI(TAG, "reset_values:001");
        Callstate.reset_values();
        // close calling activity --------
        // KHANDAQ (redesign, stage 3b): "Call ended" under the name as the screen goes, as on iOS
        // (CallBaseController.prepareForRemoval). While a call that could not go on without the microphone
        // is explained, the screen stays under the dialog and closes with it (end_call_without_microphone).
        final CallingActivity activity = ca;
        if (activity != null && !activity.isFinishing())
        {
            activity.runOnUiThread(activity::show_call_ended);
            // KHANDAQ (CALL-04, task 53): a call that is over goes into picture in picture no more.
            activity.runOnUiThread(activity::update_call_picture);
            if (!activity.explaining_call_end)
            {
                activity.finish();
            }
        }
        // close calling activity --------
    }

    synchronized public static void update_top_text_line()
    {
        // HelperGeneric.logI(TAG, "update_top_text_line(1):top_text_line_str3=" + top_text_line_str3);
        update_top_text_line(top_text_line_str3, 3);
    }

    synchronized public static void update_calling_friend_connection_status(final int conn_status)
    {
        Runnable myRunnable = new Runnable()
        {
            @Override
            public void run()
            {
                // KHANDAQ (redesign, stage 3b): the link line under the state follows the connection.
                final CallingActivity activity = ca;
                if (activity != null)
                {
                    activity.show_call_link(conn_status);
                }
                try
                {
                    if (conn_status == ToxVars.TOX_CONNECTION.TOX_CONNECTION_UDP.value)
                    {
                        calling_friend_online_status.setBackgroundColor(Color.parseColor("#04b431"));
                    }
                    else if (conn_status == ToxVars.TOX_CONNECTION.TOX_CONNECTION_TCP.value)
                    {
                        calling_friend_online_status.setBackgroundColor(Color.parseColor("#ffce00"));
                    }
                    else
                    {
                        calling_friend_online_status.setBackgroundColor(Color.parseColor("#ff0000"));
                    }
                }
                catch (Exception e)
                {
                }
            }
        };
        post_to_call_screen(myRunnable);
    }

    /**
     * KHANDAQ (27.11): posts to the call screen only once it exists. An outgoing audio call's thread updates the
     * screen right away, and on a slow phone CallingActivity.onCreate has not made the handler yet: posting to no
     * handler threw, and the throw ended that thread before toxav_call, so the screen said "Calling" while the
     * other side never rang. The screen reads the same state itself when it is created.
     */
    static boolean post_to_call_screen(final Runnable r)
    {
        final Handler handler = callactivity_handler_s;
        if (handler == null)
        {
            return false;
        }
        handler.post(r);
        return true;
    }

    synchronized public static void update_top_text_line(String text2, int linenum)
    {
        // HelperGeneric.logI(TAG, "update_top_text_line(2):str=" + text2);
        // HelperGeneric.logI(TAG, "update_top_text_line(2):top_text_line_str1=" + top_text_line_str1);
        // HelperGeneric.logI(TAG, "update_top_text_line(2):top_text_line_str2=" + top_text_line_str2);
        // HelperGeneric.logI(TAG, "update_top_text_line(2):top_text_line_str3=" + top_text_line_str3);
        // HelperGeneric.logI(TAG, "update_top_text_line(2):top_text_line_str4=" + top_text_line_str4);

        if (linenum == 3)
        {
            top_text_line_str3 = text2;
        }
        else if (linenum == 4)
        {
            top_text_line_str4 = text2;
        }

        // HelperGeneric.logI(TAG, "update_top_text_line(2b):top_text_line_str3=" + top_text_line_str3);

        Runnable myRunnable = new Runnable()
        {
            @Override
            public void run()
            {
                try
                {
                    // HelperGeneric.logI(TAG, "update_top_text_line(2c):top_text_line_str3=" + top_text_line_str3);

                    // KHANDAQ (modern call screen): show ONLY the caller name at the top. The old code
                    // concatenated str2/str3/str4 (accept-seconds + video-frame debug + bitrate/fps), which
                    // rendered the ugly "Isa 300/9900/1" the user reported. The call duration is shown in
                    // the clean timer chip instead.
                    top_text_line.setText(top_text_line_str1);
                }
                catch (Exception e)
                {
                }
            }
        };
        post_to_call_screen(myRunnable);
    }

    public static void set_debug_text(final String text)
    {
        try
        {
            Runnable myRunnable = new Runnable()
            {
                @Override
                public void run()
                {
                    try
                    {
                        debug001_text.setText(text);
                    }
                    catch (Exception e)
                    {
                        HelperGeneric.logI(TAG, "set_debug_text:EE01:" + e.getMessage());
                    }
                }
            };
            callactivity_handler_s.post(myRunnable);
        }
        catch (Exception e2)
        {
            HelperGeneric.logI(TAG, "set_debug_text:EE02:" + e2.getMessage());
        }
    }

    @Override
    protected void onPostCreate(Bundle savedInstanceState)
    {
        super.onPostCreate(savedInstanceState);
    }

    @Override
    protected void onResume()
    {
        HelperGeneric.logI(TAG, "onResume:01");

        super.onResume();
        // KHANDAQ (SEC-05): a lock may have come or gone while the screen was away.
        show_person();
        // KHANDAQ (CALL-04, task 53): the call goes on as the screen comes back, or the screen says why it ended.
        update_call_picture();

        // KHANDAQ (redesign, stage 3b): the call is over and the dialog says why; coming back to it must
        // not start the audio, the sensors, the timer or the call's network mode again.
        if (explaining_call_end)
        {
            return;
        }

        tox_set_onion_active(0);
        Callstate.incoming_one_on_one_call = false;

        try
        {
            SharedPreferences settings = PreferenceManager.getDefaultSharedPreferences(this);
            MainActivity.PREF__camera_get_preview_format = settings.getString("camera_get_preview_format", "YV12");
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR2)
        {
            if (PREF__use_H264_hw_encoding)
            {
                prepareEncoder();
                // prepareDecoder();
            }
        }
        activity_state = 1;

        // KHANDAQ (video-resume fix): re-open the camera on EVERY foreground return (e.g. the user
        // switched to another app during a video call and came back). A plain onPause->onResume does not
        // run onStart, so onStart's scheduleCameraOpen wouldn't fire — pendingCameraOpen stayed false, so
        // even when the SurfaceView was recreated (surfaceCreated -> onCameraSurfaceReady) the camera was
        // NOT re-opened, and the peer's screen went blank / froze. scheduleCameraOpen sets
        // pendingCameraOpen=true so both the immediate attempt and the surfaceCreated callback re-open it.
        if ((Callstate.accepted_call == 1) && (!Callstate.audio_call))
        {
            try
            {
                ensureCallPermissions(this::scheduleCameraOpen);
            }
            catch (Throwable ignored)
            {
            }
        }

        // ------ set audio device ------
        // ------ set audio device ------
        // ------ set audio device ------
        AudioManager manager = (AudioManager) this.getSystemService(Context.AUDIO_SERVICE);
        audio_device_icon.setVisibility(View.VISIBLE);
        try
        {
            // AAAAAAAAAAAAUDIO:1111111
            if (dh._Detect())
            {
                if (isBluetoothConnected())
                {
                    HelperGeneric.logI(TAG, "AUDIOROUTE:startBluetoothSco");
                    manager.startBluetoothSco();
                    // manager.setBluetoothScoOn(true);
                    Callstate.audio_device = 2;
                    update_audio_device_icon();
                }
                else
                {
                    // headset plugged in
                    HelperGeneric.logI(TAG, "AUDIOROUTE:onReceive:headset:plugged in");
                    Callstate.audio_device = 1;
                    set_audio_to_headset(manager);
                    update_audio_device_icon();
                    // manager.setBluetoothScoOn(false);
                }
            }
            else
            {
                audio_device_icon.setImageDrawable(null);
                HelperGeneric.logI(TAG, "onReceive:headset:setImageDrawable:null1");
            }
        }
        catch (Exception ee)
        {
            ee.printStackTrace();
            audio_device_icon.setImageDrawable(null);
            HelperGeneric.logI(TAG, "onReceive:headset:setImageDrawable:null2");
        }
        // ------ set audio device ------
        // ------ set audio device ------
        // ------ set audio device ------

        sensor_manager.registerListener(this, proximity_sensor, SensorManager.SENSOR_DELAY_NORMAL);
        sensor_manager.registerListener(this, accelerometer_sensor, SensorManager.SENSOR_DELAY_NORMAL);

        HelperGeneric.logI(TAG, "restart_audio_system__normal_call:101");
        HelperGeneric.restart_audio_system();
        requestAudioFocus();
        applyCallAudioProcessing(Callstate.audio_speaker);

        // update call time every second -----------
        final Handler ha = new Handler();
        ha.postDelayed(new Runnable()
        {

            @Override
            public void run()
            {
                // HelperGeneric.logI(TAG, "update_call_time -> call");
                update_call_time();
                if (activity_state != 0)
                {
                    ha.postDelayed(this, 1000);
                }
            }
        }, 1000);
        // update call time every second -----------

        // update every x times per second -----------
        final int update_per_sec = 8;
        final Handler ha2 = new Handler();
        ha2.postDelayed(new Runnable()
        {

            @Override
            public void run()
            {
                // HelperGeneric.logI(TAG, "update_call_time -> call");
                update_call_audio_bars();
                if (activity_state != 0)
                {
                    ha2.postDelayed(this, 1000 / update_per_sec);
                }
            }
        }, 1000 / update_per_sec);
        // update every x times per second -----------

        if (Callstate.audio_call)
        {
            toggle_osd_view_including_cam_preview(!Callstate.audio_call);
        }

        // ------- start audio calling service and notification -------
        HelperGeneric.logI(TAG, "call_audio_service:start");
        NotificationManager nmn3 = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O)
        {
            // KHANDAQ (testers' ideas, 0.2.67): the channel is named in the four languages and without "Tox"; its
            // description said its id.
            String channelName = getString(R.string.notification_channel_call);
            int importance = NotificationManager.IMPORTANCE_DEFAULT;
            channelId = "trifa_call_audio_play";
            notification_channel_call_audio_play_service = new NotificationChannel(channelId, channelName, importance);
            notification_channel_call_audio_play_service.setDescription(getString(R.string.notification_channel_call_desc));
            notification_channel_call_audio_play_service.setSound(null, null);
            notification_channel_call_audio_play_service.enableVibration(false);
            nmn3.createNotificationChannel(notification_channel_call_audio_play_service);
        }
        try
        {
            Intent i = new Intent(this, CallAudioService.class);
            startService(i);
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "call_audio_service:EE01:" + e.getMessage());
            e.printStackTrace();
        }
        // ------- start audio calling service and notification -------

        HelperGeneric.logI(TAG, "onResume:99");
    }

    @RequiresApi(api = Build.VERSION_CODES.LOLLIPOP)
    void toggle_camera()
    {
        if (!HelperCall.hasCameraPermission(this))
        {
            // E21: the system asks first; refused, the reason is said once over the call with the way to
            // the settings, as for an answer without the camera. It used to be a toast at once.
            pendingCallPermissionAction = () -> {
                if (HelperCall.hasCameraPermission(this))
                {
                    toggle_camera();
                    return;
                }
                dismiss_call_explanation();
                call_explanation = HelperCall.explainMissingPermission(this, false, null);
            };
            HelperCall.requestCallPermissions(this, false);
            return;
        }

        runOnUiThread(new Runnable()
        {
            @Override
            public void run()
            {
                // KHANDAQ (task 58): the other camera, either way, the call going on. With no camera on that side the
                // one there is stays; one that does not open (doOpenCamera) or shows nothing gives the call back the
                // camera it had. Which camera is open says what the next Flip turns to. A Flip that could not turn
                // says so briefly.
                final boolean front = (active_camera_type != FRONT_CAMERA_USED);
                if (!CameraWrapper.hasCamera(front))
                {
                    HelperGeneric.logI(TAG, "toggle_camera:no camera on that side:front=" + front);
                    say_no_camera();
                    return;
                }
                try
                {
                    CameraWrapper.camera_preview_size2 = null;
                    CameraWrapper.getInstance().doOpenCamera(CallingActivity.this, front);
                    if ((!CameraWrapper.getInstance().isRunning()) && (CameraWrapper.frontOpen() == front))
                    {
                        HelperGeneric.logI(TAG, "toggle_camera:the camera shows nothing:front=" + front);
                        CameraWrapper.getInstance().doOpenCamera(CallingActivity.this, !front);
                    }
                }
                catch (Exception e)
                {
                    HelperGeneric.logI(TAG, "toggle_camera:EE:" + e.getMessage());
                }
                if (CameraWrapper.mCamera != null)
                {
                    active_camera_type = CameraWrapper.frontOpen() ? FRONT_CAMERA_USED : BACK_CAMERA_USED;
                }
                HelperGeneric.logI(TAG, "toggle_camera:active_camera_type=" + active_camera_type);
                if ((!CameraWrapper.getInstance().isRunning()) || (CameraWrapper.frontOpen() != front))
                {
                    say_no_camera();
                }
            }
        });
    }

    /** KHANDAQ (task 58): a Flip that could not turn, said briefly in the words the chat has for no camera. */
    private void say_no_camera()
    {
        ToastGate.show(this, getText(R.string.attach_no_camera), Toast.LENGTH_SHORT, ToastGate.Keep.LIFE);
    }

    // -------------------------------------------------------
    // TODO
    // this is a bad workaround to really show the cam preview
    // -------------------------------------------------------
    static void reinit_camera(CallingActivity c)
    {
        try
        {
            HelperGeneric.logI(TAG, "active_camera_type(1)=" + active_camera_type);
            CameraWrapper.getInstance().doStopCamera();
            HelperGeneric.logI(TAG, "active_camera_type(2)=" + active_camera_type);
            CameraWrapper.camera_preview_size2 = null;
            HelperGeneric.logI(TAG, "active_camera_type(3)=" + active_camera_type);
            CameraWrapper.getInstance().doOpenCamera(c, true);
            HelperGeneric.logI(TAG, "active_camera_type(4)=" + active_camera_type);
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "reinit_camera:EE01:" + e.getMessage());
        }
    }

    @Override
    protected void onDestroy()
    {
        // KHANDAQ (task 23): a screen closed from picture in picture never passed the rest of onStop.
        if (sensor_manager != null)
        {
            sensor_manager.unregisterListener(this);
        }
        final DisplayManager displays = (DisplayManager) getSystemService(Context.DISPLAY_SERVICE);
        if (displays != null)
        {
            displays.unregisterDisplayListener(displayListener);
        }
        // KHANDAQ (redesign, stage 3b): the access dialog goes with the screen, without closing it twice.
        dismiss_call_explanation();
        // KHANDAQ (sounds, 29.11): no ringback outlives the call screen; a screen that a new call already replaced
        // leaves that call's tones alone.
        if (isFinishing() && (ca == this))
        {
            KhandaqSounds.CALL.screenClosed();
        }
        // KHANDAQ (accessibility A-16): "Connected" never outlives the screen (its line ends it too as it goes).
        if (call_state_speech != null)
        {
            call_state_speech.end();
        }
        super.onDestroy();
        // KHANDAQ (leak): this Activity holds its whole view tree in static fields (needed for the
        // cross-thread call-audio/video callbacks). They were never cleared, leaking the destroyed
        // Activity. Null them here, but only if we are still the current owner — a rapid re-open may
        // have already reassigned `ca` to a new instance, and we must not clobber its fields.
        if (ca == this)
        {
            ca = null;
            mContentView = null;
            calling_activity_top_viewgroup_vg = null;
            caller_avatar_view = null;
            accept_button = null;
            camera_toggle_button = null;
            mute_button = null;
            audio_speaker_button = null; // KHANDAQ (#F2a)
            video_box_speaker_button = null;
            video_box_aec_button = null;
            video_speaker_aec = null;
            video_box_aec = null;
            calling_friend_online_status = null;
            audio_device_icon = null;
            top_text_line = null;
            cameraSurfacePreview = null;
            call_stage = null;
            drawingOverlay = null;
            right_top_text_1 = null;
            right_top_text_1b = null;
            right_top_text_2 = null;
            right_top_text_3 = null;
            right_top_text_4 = null;
            right_left_text_1 = null;
            debug001_text = null;
            box_right_volumeslider_01 = null;
            volume_slider_seekbar_01 = null;
            video_add_delay_slider_seekbar_01 = null;
            video_add_delay_slider_infotext_01 = null;
            video_box_self_preview_01 = null;
            video_box_left_top_01 = null;
            video_box_right_top_01 = null;
        }
    }

    @Override
    protected void onPause()
    {
        super.onPause();

        // KHANDAQ (calls, 27.11): the audio is no longer started again here. It was, to record with the speaker's
        // preset once the screen was left; a call records with one preset now on every route (native-audio-jni), so
        // the restart changed nothing but broke the sound each time the screen went (picture in picture, the lock).

        // KHANDAQ (task 23): picture in picture keeps the camera and sends it, so it keeps following how the phone is
        // held; the frames we send went out at the last turn before it, sideways once the phone was turned. The
        // proximity sensor goes either way; the rest goes in onStop.
        if ((Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) && isInPictureInPictureMode())
        {
            sensor_manager.unregisterListener(this, proximity_sensor);
        }
        else
        {
            sensor_manager.unregisterListener(this);
        }

        try
        {
            if (wl1 != null)
            {
                if (wl1.isHeld())
                {
                    wl1.release();
                }
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }

        try
        {
            if (wl2 != null)
            {
                if (wl2.isHeld())
                {
                    wl2.release();
                }
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
    }

    static void stop_active_call()
    {
        activity_state = 0;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR2)
        {
            if (PREF__use_H264_hw_encoding)
            {
                releaseEncoder();
                // releaseDecoder_h264();
            }
        }

        stop_ringtone();
        HelperGeneric.stop_audio_system();

        // ------ shutdown audio device ------
        // ------ shutdown audio device ------
        // ------ shutdown audio device ------
        AudioManager manager = (AudioManager) context_s.getSystemService(Context.AUDIO_SERVICE);
        try
        {
            if (dh._Detect())
            {
                if (isBluetoothConnected())
                {
                    HelperGeneric.logI(TAG, "AUDIOROUTE:stopBluetoothSco:2");
                    Callstate.audio_device = 0;
                    manager.stopBluetoothSco();
                    set_audio_to_loudspeaker(manager);
                }
            }
        }
        catch (Exception ee)
        {
            ee.printStackTrace();
        }
        // ------ shutdown audio device ------
        // ------ shutdown audio device ------
        // ------ shutdown audio device ------

        reset_audio_mode();

        tox_set_onion_active(1);

        HelperGeneric.logI(TAG, "onPause:on_call_ended_actions");
        on_call_ended_actions();
    }

    /**
     * KHANDAQ (calls stage, 26.11): the camera stops when the screen goes out of sight, as it did when the old
     * SurfaceView lost its surface; a TextureView keeps its texture, so nothing else would stop it. onStart
     * opens it again on an accepted call. Picture in picture keeps it: the other person still sees you there.
     */
    @Override
    protected void onStop()
    {
        super.onStop();
        if ((Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) && isInPictureInPictureMode())
        {
            return;
        }
        screen_gone();
    }

    /**
     * KHANDAQ (task 23; CALL-04, task 53): the screen is gone, picture in picture too, as it stops outside the picture
     * (onStop) or as the picture is closed (onPictureInPictureModeChanged): nothing is sent, nothing is followed, and
     * the other side is told that our video pauses, so they show our tile and not our last picture.
     */
    private void screen_gone()
    {
        sensor_manager.unregisterListener(this);
        final DisplayManager displays = (DisplayManager) getSystemService(Context.DISPLAY_SERVICE);
        if (displays != null)
        {
            displays.unregisterDisplayListener(displayListener);
        }
        try
        {
            CameraWrapper.getInstance().doStopCamera();
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "screen_gone:doStopCamera:EE:" + e.getMessage());
        }
        if (call_stage != null)
        {
            call_stage.onCameraGone();
        }
        pause_our_video();
    }

    /**
     * KHANDAQ (CALL-04, task 53): one rate of 0, as Camera off gives (own_camera_off), takes our video off the call
     * for the other side while our camera is stopped with the screen out of sight. The call screen's Camera stays on.
     */
    private void pause_our_video()
    {
        if (!AirCallOnTop.pausesOurVideo(Callstate.accepted_call == 1, !Callstate.audio_call,
                                         Callstate.our_video_paused))
        {
            return;
        }
        final long fn = tox_friend_by_public_key__wrapper(Callstate.friend_pubkey);
        if (fn < 0)
        {
            return;
        }
        // toxav refuses a rate while its call signalling is busy (msi_change_capabilities takes its lock only when
        // free): our video counts as paused only where the rate of 0 took, so Camera off still takes it off otherwise.
        if (toxav_bit_rate_set(fn, -1, 0) == 1)
        {
            Callstate.our_video_paused = true;
        }
        else
        {
            HelperGeneric.logI(TAG, "pause_our_video:toxav refused the rate of 0");
        }
    }

    /**
     * KHANDAQ (CALL-04, task 53): our camera opened again after the screen paused our video: the rates of Camera on
     * (AirCallStage.cameraOnRates) give it back at the call's rate.
     */
    private void resume_our_video()
    {
        final boolean resumes = AirCallOnTop.resumesOurVideo(Callstate.our_video_paused, !Callstate.audio_call);
        Callstate.our_video_paused = false;
        if (!resumes)
        {
            return;
        }
        final long fn = tox_friend_by_public_key__wrapper(Callstate.friend_pubkey);
        if (fn < 0)
        {
            return;
        }
        for (final long rate : AirCallStage.cameraOnRates(Callstate.video_bitrate))
        {
            toxav_bit_rate_set(fn, -1, rate);
        }
    }

    /**
     * KHANDAQ (calls stage, 26.11): the screen turned or was resized (a tablet, a window): the camera's preview
     * turns with the display and the stage lays out again (R11).
     */
    @Override
    public void onConfigurationChanged(@NonNull final Configuration newConfig)
    {
        super.onConfigurationChanged(newConfig);
        displayTurned();
    }

    /**
     * KHANDAQ (task 23): a display turned half way round (landscape to the other landscape) changes no
     * configuration, so onConfigurationChanged never heard of it and your preview stood upside down until the
     * next one. The display's own changes turn it as well.
     */
    private final DisplayManager.DisplayListener displayListener = new DisplayManager.DisplayListener()
    {
        private int lastRotation = -1;

        @Override
        public void onDisplayAdded(final int displayId)
        {
        }

        @Override
        public void onDisplayRemoved(final int displayId)
        {
        }

        @Override
        public void onDisplayChanged(final int displayId)
        {
            final int rotation = CameraWrapper.displayDegrees();
            if (rotation == lastRotation)
            {
                return;
            }
            lastRotation = rotation;
            displayTurned();
        }
    };

    /** The display turned or the window was resized: your preview turns with it and the stage lays out again. */
    private void displayTurned()
    {
        CameraWrapper.refreshDisplayOrientation();
        if (call_stage != null)
        {
            call_stage.requestRelayout();
        }
    }

    // ---------------
    @RequiresApi(api = Build.VERSION_CODES.LOLLIPOP)
    @Override
    protected void onStart()
    {
        HelperGeneric.logI(TAG, "onStart:01");
        org.khandaq.messenger.HelperCallNotification.cancel(this);
        super.onStart();
        final DisplayManager displays = (DisplayManager) getSystemService(Context.DISPLAY_SERVICE);
        if (displays != null)
        {
            displays.registerDisplayListener(displayListener, callactivity_handler);
        }

        if (Callstate.accepted_call == 1)
        {
            ensureCallPermissions(this::scheduleCameraOpen);
        }

        HelperGeneric.logI(TAG, "onStart:99");
    }

    private void initUI()
    {
        drawingOverlay = findViewById(R.id.camera_drawing_overlay);
        cameraSurfacePreview = (CameraSurfacePreview) findViewById(R.id.camera_surfaceview);

        drawingOverlay.setVisibility(View.INVISIBLE);
    }

    private void initViewParams()
    {
        /*
        ViewGroup.LayoutParams params = cameraSurfacePreview.getLayoutParams();
        DisplayMetrics displayMetrics = this.getResources().getDisplayMetrics();
        int screenWidth = displayMetrics.widthPixels;
        int screenHeight = displayMetrics.heightPixels;
        params.width = MATCH_PARENT; // screenWidth;
        params.height = MATCH_PARENT; // screenHeight;
        mPreviewRate = (float) screenHeight / (float) screenWidth;
        cameraSurfacePreview.setLayoutParams(params);
        */
    }

    @Override
    public void cameraHasOpened()
    {
        runOnUiThread(new Runnable()
        {
            @Override
            public void run()
            {
                HelperGeneric.logI(TAG, "cameraHasOpened:**************** CAMERA OPEN ****************");
                Callstate.camera_opened = true;
                // KHANDAQ (CALL-04, task 53): our video goes on where the screen out of sight paused it.
                resume_our_video();
                // KHANDAQ (#247): the self-preview starts hidden (it would be an empty frame in an audio
                // call) — reveal it now that there is a camera feeding it.
                try
                {
                    if (CallingActivity.video_box_self_preview_01 != null)
                    {
                        CallingActivity.video_box_self_preview_01.setVisibility(View.VISIBLE);
                    }
                }
                catch (Exception ignored)
                {
                }
                try
                {
                    if (cameraSurfacePreview == null)
                    {
                        return;
                    }

                    final SurfaceTexture texture = cameraSurfacePreview.getPreviewTexture();
                    HelperGeneric.logI(TAG, "cameraHasOpened:texture=" + texture);
                    if (texture != null)
                    {
                        CameraWrapper.getInstance().doStartPreview(texture, mPreviewRate);
                    }
                }
                catch (Exception e)
                {
                    HelperGeneric.logI(TAG, "cameraHasOpened:EE01:" + e.getMessage());
                }
            }
        });
    }

    public void turnOnScreen()
    {
        if (PREF__allow_screen_off_in_audio_call)
        {
            turnOnScreen__old();
        }
        else
        {
            turnOnScreen__new();
        }
    }

    public void turnOffScreen()
    {
        if (PREF__allow_screen_off_in_audio_call)
        {
            turnOffScreen__old();
        }
        else
        {
            turnOffScreen__new();
        }
    }

    public void turnOnScreen__new()
    {
        try
        {
            mContentView.setVisibility(View.VISIBLE);
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }

        HelperGeneric.logI(TAG, "turn*ON*Screen");
        Callstate.other_video_enabled = 1;
        Callstate.my_video_enabled = 1;
    }

    public void turnOffScreen__new()
    {
        try
        {
            // in case the phone does not really turn the screen off
            mContentView.setVisibility(View.INVISIBLE);
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }

        HelperGeneric.logI(TAG, "turnOffScreen");
        Callstate.other_video_enabled = 0;
        Callstate.my_video_enabled = 0;
    }

    public void turnOnScreen__old()
    {
        mContentView.setVisibility(View.VISIBLE);

        // turn on screen
        try
        {
            if (wl2 != null)
            {
                if (wl2.isHeld())
                {
                    wl2.release();
                }
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }

        HelperGeneric.logI(TAG, "turn*ON*Screen");
        Callstate.other_video_enabled = 1;
        Callstate.my_video_enabled = 1;

        if (wl1 == null)
        {
            wl1 = pm.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP,
                                 "trifa:trifa_screen_on");
        }

        try
        {
            if (wl1 != null)
            {
                if (!wl1.isHeld())
                {
                    wl1.acquire();
                }
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
    }

    @TargetApi(21)
    public void turnOffScreen__old()
    {
        try
        {
            if (wl1 != null)
            {
                if (wl1.isHeld())
                {
                    wl1.release();
                }
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }


        HelperGeneric.logI(TAG, "turnOffScreen");
        Callstate.other_video_enabled = 0;
        Callstate.my_video_enabled = 0;

        // turn off screen
        if (wl2 == null)
        {
            wl2 = pm.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "trifa:trifa_screen_OFF");
        }


        try
        {
            if (wl2 != null)
            {
                if (!wl2.isHeld())
                {
                    wl2.acquire();
                }
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }


        // in case the phone does not really turn the screen off
        mContentView.setVisibility(View.INVISIBLE);
    }

    static void requestAudioFocus()
    {
        if (audio_manager_s == null)
        {
            return;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
        {
            AudioAttributes playbackAttributes = new AudioAttributes.Builder().setUsage(
                    AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(
                    AudioAttributes.CONTENT_TYPE_SPEECH).build();
            AudioFocusRequest focusRequest = new AudioFocusRequest.Builder(
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(
                    playbackAttributes).setAcceptsDelayedFocusGain(true).setOnAudioFocusChangeListener(
                    new AudioManager.OnAudioFocusChangeListener()
                    {
                        @Override
                        public void onAudioFocusChange(int i)
                        {
                        }
                    }).build();
            audio_manager_s.requestAudioFocus(focusRequest);
        }
        else
        {
            audio_manager_s.requestAudioFocus(null, AudioManager.STREAM_VOICE_CALL,
                                              AudioManager.AUDIOFOCUS_GAIN_TRANSIENT);
        }
    }

    static void applyCallAudioProcessing(boolean speaker)
    {
        try
        {
            // KHANDAQ (#188, then CALL-05): echo cancellation, noise reduction and the automatic level are on by
            // default on every route, as on iOS and the desktop, and each follows its row in Settings > Calls
            // (docs/DESIGN-call-quality.md). They were forced on here, so the rows changed nothing in a call.
            set_gainprocessing_active(PREF__gainprocessing_active ? 1 : 0);
            set_aec_active(PREF__use_software_aec ? 1 : 0);
            set_rnnoise_active(PREF__rnnoise_active ? 1 : 0);
            na_set_audio_play_volume_percent(PREF__audio_play_volume_percent);
            // KHANDAQ (calls, 27.11): no boost on the speaker, which plays at its full volume. Tripled, the voice
            // was clipped, and a clipped voice is an echo the canceller cannot take out: it came back to the other
            // side. The earpiece keeps its double.
            na_set_call_playback_gain(speaker ? 1 : 2);
            if (audio_manager_s != null)
            {
                applyCallStreamVolume(audio_manager_s, speaker);
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
    }

    @Override
    public void onSensorChanged(SensorEvent event)
    {
        if (event.sensor.getType() == Sensor.TYPE_PROXIMITY)
        {
            if (Callstate.audio_speaker)
            {
                if (event.values[0] >= proximity_sensor.getMaximumRange())
                {
                    turnOnScreen();
                }
                return;
            }

            if (event.values[0] < proximity_sensor.getMaximumRange())
            {
                turnOffScreen();
            }
            else
            {
                turnOnScreen();
            }
        }
        else if (event.sensor.getType() == Sensor.TYPE_ACCELEROMETER)
        {
            try
            {
                if (event.values.length > 2)
                {
                    //Log.d(TAG, "onSensorChanged: x=" + event.values[0] + "  y=" + event.values[1] + "  z=" +
                    //           event.values[2]);

                    synchronized(VIDEO_ROTATION_LOCK)
                    {
                        float x = event.values[0];
                        float y = event.values[1];

                        if (x < 5 && x > -5 && y > 5)
                        {
                            if (device_orientation != 0)
                            {
                                device_orientation = 0;
                                //Log.d(TAG, "onSensorChanged:device_orientation=" + device_orientation);
                                CameraWrapper.camera_video_rotate_angle = getRotation();
                                video_output_orentation_update();
                            }
                        }
                        else if (x < -5 && y < 5 && y > -5)
                        {
                            if (device_orientation != 90)
                            {
                                device_orientation = 90;
                                //Log.d(TAG, "onSensorChanged:device_orientation=" + device_orientation);
                                CameraWrapper.camera_video_rotate_angle = getRotation();
                                video_output_orentation_update();
                            }
                        }
                        else if (x < 5 && x > -5 && y < -5)
                        {
                            if (device_orientation != 180)
                            {
                                device_orientation = 180;
                                //Log.d(TAG, "onSensorChanged:device_orientation=" + device_orientation);
                                CameraWrapper.camera_video_rotate_angle = getRotation();
                                video_output_orentation_update();
                            }
                        }
                        else if (x > 5 && y < 5 && y > -5)
                        {
                            if (device_orientation != 270)
                            {
                                device_orientation = 270;
                                //Log.d(TAG, "onSensorChanged:device_orientation=" + device_orientation);
                                CameraWrapper.camera_video_rotate_angle = getRotation();
                                video_output_orentation_update();
                            }
                        }
                    }
                }
            }
            catch (Exception e)
            {
                e.printStackTrace();
            }
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy)
    {

    }

    static void toggle_cam_preview(boolean visible, boolean alpha_only)
    {
        if (alpha_only)
        {
            if (visible)
            {
                Runnable myRunnable = new Runnable()
                {
                    @Override
                    public void run()
                    {
                        try
                        {
                            cameraSurfacePreview.setAlpha(1.0f);
                        }
                        catch (Exception e)
                        {
                            e.printStackTrace();
                        }

                    }
                };
                CallingActivity.callactivity_handler_s.post(myRunnable);
            }
            else
            {
                Runnable myRunnable = new Runnable()
                {
                    @Override
                    public void run()
                    {
                        try
                        {
                            cameraSurfacePreview.setAlpha(0.0f);
                        }
                        catch (Exception e)
                        {
                            e.printStackTrace();
                        }

                    }
                };
                CallingActivity.callactivity_handler_s.post(myRunnable);
            }
        }
        else
        {
            if (visible)
            {
                Runnable myRunnable = new Runnable()
                {
                    @Override
                    public void run()
                    {
                        try
                        {
                            cameraSurfacePreview.setVisibility(View.VISIBLE);
                        }
                        catch (Exception e)
                        {
                            e.printStackTrace();
                        }

                    }
                };
                CallingActivity.callactivity_handler_s.post(myRunnable);
            }
            else
            {
                Runnable myRunnable = new Runnable()
                {
                    @Override
                    public void run()
                    {
                        try
                        {
                            cameraSurfacePreview.setVisibility(View.INVISIBLE);
                        }
                        catch (Exception e)
                        {
                            e.printStackTrace();
                        }

                    }
                };
                CallingActivity.callactivity_handler_s.post(myRunnable);
            }
        }
    }

    static void toggle_osd_view_including_cam_preview(boolean visible)
    {
        toggle_cam_preview(visible, false);
        toggle_osd_views(visible, true);
    }

    static void toggle_osd_views(boolean visible, boolean for_audio_call)
    {
        if (visible)
        {
            Runnable myRunnable = new Runnable()
            {
                @Override
                public void run()
                {
                    try
                    {
                        CallingActivity.video_box_left_top_01.setVisibility(View.VISIBLE);

                        // KHANDAQ (call-screen report, 17 Aug): everything below used to be turned back
                        // ON here, which is how a user on a RELEASE build ended up staring at
                        // "O:H264:2700 / I:H264:2700 / AO:20 296 / IN 8 fps / Out 29 fps", an "AEC: 0"
                        // chip and two unlabelled sliders in the middle of a video call — two taps on
                        // their own camera preview was all it took. hide_legacy_call_debug_ui() runs
                        // once in onCreate, so it could not save them; this branch simply undid it.
                        //
                        // These are expert diagnostics (codec + bitrate, frame counters, echo
                        // canceller, a video-delay slider that feeds toxav, and a PERSISTED playback
                        // volume the user could drag to silence and never find again). They belong in a
                        // debug build, and nowhere near someone trying to take a call.
                        if (BuildConfig.DEBUG)
                        {
                            CallingActivity.video_box_right_top_01.setVisibility(View.VISIBLE);
                            CallingActivity.right_top_text_1.setVisibility(View.VISIBLE);
                            CallingActivity.right_top_text_1b.setVisibility(View.VISIBLE);
                            CallingActivity.right_top_text_2.setVisibility(View.VISIBLE);
                            CallingActivity.right_top_text_3.setVisibility(View.VISIBLE);
                            CallingActivity.right_top_text_4.setVisibility(View.VISIBLE);
                            CallingActivity.box_right_volumeslider_01.setVisibility(View.VISIBLE);

                            CallingActivity.video_add_delay_slider_infotext_01.setVisibility(View.VISIBLE);
                            CallingActivity.video_add_delay_slider_seekbar_01.setVisibility(View.VISIBLE);
                            CallingActivity.video_box_aec.setVisibility(View.VISIBLE);
                        }
                        else
                        {
                            keep_legacy_osd_hidden();
                        }

                        // KHANDAQ (#246): the legacy floating speaker toggle stays hidden — the bottom
                        // control row owns that control now (see hide_legacy_call_debug_ui).
                        CallingActivity.video_speaker_aec.setVisibility(View.GONE);
                    }
                    catch (Exception e)
                    {
                        e.printStackTrace();
                    }

                }
            };
            CallingActivity.callactivity_handler_s.post(myRunnable);
        }
        else
        {
            Runnable myRunnable = new Runnable()
            {
                @Override
                public void run()
                {
                    try
                    {
                        if (for_audio_call)
                        {
                            CallingActivity.video_box_left_top_01.setVisibility(View.VISIBLE);
                            CallingActivity.video_box_right_top_01.setVisibility(View.VISIBLE);
                            CallingActivity.right_top_text_1.setVisibility(View.INVISIBLE);
                            CallingActivity.right_top_text_1b.setVisibility(View.INVISIBLE);
                            CallingActivity.right_top_text_2.setVisibility(View.INVISIBLE);
                            CallingActivity.right_top_text_3.setVisibility(View.INVISIBLE);
                            CallingActivity.right_top_text_4.setVisibility(View.INVISIBLE);
                            CallingActivity.box_right_volumeslider_01.setVisibility(View.VISIBLE);

                            CallingActivity.video_add_delay_slider_infotext_01.setVisibility(View.INVISIBLE);
                            CallingActivity.video_add_delay_slider_seekbar_01.setVisibility(View.INVISIBLE);
                            CallingActivity.video_box_aec.setVisibility(View.VISIBLE);
                            CallingActivity.video_speaker_aec.setVisibility(View.GONE); // KHANDAQ (#246)

                        }
                        else
                        {
                            CallingActivity.video_box_left_top_01.setVisibility(View.INVISIBLE);
                            CallingActivity.video_box_right_top_01.setVisibility(View.INVISIBLE);
                            CallingActivity.box_right_volumeslider_01.setVisibility(View.INVISIBLE);
                            CallingActivity.video_add_delay_slider_infotext_01.setVisibility(View.INVISIBLE);
                            CallingActivity.video_add_delay_slider_seekbar_01.setVisibility(View.INVISIBLE);
                            CallingActivity.video_box_aec.setVisibility(View.INVISIBLE);
                            CallingActivity.video_speaker_aec.setVisibility(View.INVISIBLE);
                        }

                        keep_legacy_osd_hidden();
                    }
                    catch (Exception e)
                    {
                        e.printStackTrace();
                    }

                }
            };
            CallingActivity.callactivity_handler_s.post(myRunnable);
        }
    }

    /** KHANDAQ (#247): hide_legacy_call_debug_ui() runs once in onCreate, but toggle_osd_views brings
     *  the same expert widgets back whenever the OSD is shown — which is why a plain audio call still
     *  displayed the "AEC: 0" chip, the volume / video-delay sliders and the bitrate texts. Re-assert
     *  the hidden set after every OSD toggle so they stay gone for end users. */
    private static void keep_legacy_osd_hidden()
    {
        final View[] legacy = {
                CallingActivity.video_box_right_top_01, CallingActivity.right_top_text_1,
                CallingActivity.right_top_text_1b, CallingActivity.right_top_text_2,
                CallingActivity.right_top_text_3, CallingActivity.right_top_text_4,
                CallingActivity.box_right_volumeslider_01,
                CallingActivity.video_add_delay_slider_infotext_01,
                CallingActivity.video_add_delay_slider_seekbar_01,
                CallingActivity.video_box_aec, CallingActivity.video_speaker_aec,
        };
        for (final View v : legacy)
        {
            try { if (v != null) { v.setVisibility(View.GONE); } } catch (Exception ignored) {}
        }
    }

    void update_call_time()
    {
        // KHANDAQ (redesign, stage 3b): the state in words until the call is up, then the timer
        // (show_call_state); it used to be "..." and a zero-padded clock.
        show_call_state();
    }

    static void update_audio_device_icon()
    {
        Runnable myRunnable = new Runnable()
        {
            @Override
            public void run()
            {
                try
                {
                    HelperGeneric.logI(TAG, "update_audio_device_icon:enter");

                    if (Callstate.audio_device == 0)
                    {
                        HelperGeneric.logI(TAG, "update_audio_device_icon:clear");
                        audio_device_icon.setImageDrawable(null);
                    }
                    else if (Callstate.audio_device == 1)
                    {
                        HelperGeneric.logI(TAG, "update_audio_device_icon:headset");
                        Drawable d4 = new IconicsDrawable(ca).icon(GoogleMaterial.Icon.gmd_headset).backgroundColor(
                                Color.TRANSPARENT).color(android.graphics.Color.WHITE).sizeDp(
                                80);
                        audio_device_icon.setImageDrawable(d4);
                    }
                    else if (Callstate.audio_device == 2)
                    {
                        HelperGeneric.logI(TAG, "update_audio_device_icon:bluetooth");
                        Drawable d4 = new IconicsDrawable(ca).icon(
                                GoogleMaterial.Icon.gmd_bluetooth_audio).backgroundColor(Color.TRANSPARENT).color(
                                android.graphics.Color.WHITE).sizeDp(80);
                        audio_device_icon.setImageDrawable(d4);
                    }
                    else // audio_device == ??
                    {
                        HelperGeneric.logI(TAG, "update_audio_device_icon:null");
                        audio_device_icon.setImageDrawable(null);
                    }
                }
                catch (Exception e)
                {
                    HelperGeneric.logI(TAG, "update_audio_device_icon:EE:" + e.getMessage());
                }
            }
        };
        callactivity_handler_s.post(myRunnable);
    }

    static void set_video_delay_ms()
    {
        Runnable myRunnable = new Runnable()
        {
            @Override
            public void run()
            {
                try
                {
                    try
                    {
                        toxav_option_set(tox_friend_by_public_key__wrapper(Callstate.friend_pubkey),
                                         ToxVars.TOXAV_OPTIONS_OPTION.TOXAV_DECODER_VIDEO_ADD_DELAY_MS.value,
                                         -PREF__video_play_delay_ms);
                    }
                    catch (Exception e)
                    {
                        e.printStackTrace();
                        HelperGeneric.logI(TAG, "TOXAV_DECODER_VIDEO_ADD_DELAY_MS:EE:" + e.getMessage());
                    }

                    try
                    {
                        int res = toxav_option_set(tox_friend_by_public_key__wrapper(Callstate.friend_pubkey),
                                                   ToxVars.TOXAV_OPTIONS_OPTION.TOXAV_DECODER_VIDEO_BUFFER_MS.value,
                                                   GLOBAL_AV_BUFFER_MS);
                        HelperGeneric.logI(TAG,
                              "TOXAV_DECODER_VIDEO_BUFFER_MS:002 set to ms=" + GLOBAL_AV_BUFFER_MS + ":res=" + res);
                    }
                    catch (Exception e)
                    {
                        e.printStackTrace();
                        HelperGeneric.logI(TAG, "TOXAV_DECODER_VIDEO_BUFFER_MS:EE:" + e.getMessage());
                    }

                    video_add_delay_slider_infotext_01.setText(
                            context_s.getString(R.string.CallingActivity_0) + " " + PREF__video_play_delay_ms + " ms");
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }

                try
                {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N)
                    {
                        video_add_delay_slider_seekbar_01.setProgress((PREF__video_play_delay_ms / 5), true);
                    }
                    else
                    {
                        video_add_delay_slider_seekbar_01.setProgress((PREF__video_play_delay_ms / 5));
                    }
                }
                catch (Exception ee)
                {
                    ee.printStackTrace();
                }

            }
        };
        CallingActivity.callactivity_handler_s.post(myRunnable);
    }

    static void set_audio_play_volume()
    {
        Runnable myRunnable = new Runnable()
        {
            @Override
            public void run()
            {
                try
                {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N)
                    {
                        volume_slider_seekbar_01.setProgress(PREF__audio_play_volume_percent, true);
                    }
                    else
                    {
                        volume_slider_seekbar_01.setProgress(PREF__audio_play_volume_percent);
                    }
                }
                catch (Exception ee)
                {
                    ee.printStackTrace();
                }

                try
                {
                    set_audio_play_volume_percent(PREF__audio_play_volume_percent);
                    na_set_audio_play_volume_percent(PREF__audio_play_volume_percent);
                }
                catch (Exception ee)
                {
                    ee.printStackTrace();
                }
            }
        };
        CallingActivity.callactivity_handler_s.post(myRunnable);
    }

    // actions to take when a call starts by:
    // a) accepting an incoming call
    // b) the other party accepting our call invitation
    static void on_call_started_actions()
    {
        // KHANDAQ (cross-platform video fix): force the toxav video encoder to VP8. The TRIfA native
        // toxcore defaults its encoder to H264, but iOS (objcTox) ships only a VP8 decoder — so an
        // Android->iOS video call sent H264 that iOS could not decode ("Bitstream not supported by this
        // decoder", video.m:326) and showed the remote video BLACK. VP8 is decodable on both platforms.
        // (Android<->Android stays fine on VP8.) Verified via iPhone device logs on a live 2-device call.
        try
        {
            long fn_codec = tox_friend_by_public_key__wrapper(Callstate.friend_pubkey);
            if (fn_codec >= 0)
            {
                toxav_option_set(fn_codec, ToxVars.TOXAV_OPTIONS_OPTION.TOXAV_ENCODER_CODEC_USED.value,
                                 ToxVars.TOXAV_ENCODER_CODEC_USED_VALUE.TOXAV_ENCODER_CODEC_USED_VP8.value);
            }
        }
        catch (Throwable ignored)
        {
        }

        set_min_and_max_video_bitrate();
        applyActiveCallVideoBitrate();
        set_video_delay_ms();
        set_audio_play_volume();
        stop_ringtone();
        // KHANDAQ (ring-audio fix): the call is now accepted -> bring up the call audio route here
        // (earpiece/loudspeaker + MODE_IN_COMMUNICATION). Previously this ran in onCreate before answer,
        // which muffled the ringtone. Skip if a headset/BT already owns the route (audio_device != 0),
        // leaving onResume's headset handling in charge.
        try
        {
            AudioManager manager = MainActivity.audio_manager_s;
            if (manager != null && Callstate.audio_device == 0)
            {
                if (Callstate.audio_speaker)
                {
                    set_audio_to_loudspeaker(manager);
                }
                else
                {
                    set_audio_to_ear(manager);
                }
            }
            else
            {
                set_calling_audio_mode();
            }
        }
        catch (Exception e)
        {
            set_calling_audio_mode();
        }
        applyCallAudioProcessing(Callstate.audio_speaker);
        requestAudioFocus();
        // KHANDAQ (sounds, 29.11): the ringback stops, and call_connected plays once, on the call's route.
        KhandaqSounds.CALL.connected();

        Runnable myRunnable = new Runnable()
        {
            @Override
            public void run()
            {
                try
                {
                    // KHANDAQ (#247): the self-preview only means something once the camera is actually
                    // open. On an audio call it was an empty bordered rectangle parked in the corner.
                    // (my_video_enabled defaults to 1 and stays 1 in audio calls, so it can't be used.)
                    // An audio call marks the camera "opened" without opening it (scheduleCameraOpen), so
                    // that flag alone still showed the empty frame there.
                    CallingActivity.video_box_self_preview_01.setVisibility(
                            AirCallStage.ownBoxUp(Callstate.audio_call, Callstate.camera_opened, pendingCameraOpen)
                            ? View.VISIBLE : View.GONE);
                    CallingActivity.video_box_left_top_01.setVisibility(View.VISIBLE);
                    // KHANDAQ (modern call screen): keep the debug bitrate/fps stats box hidden.
                    // CallingActivity.video_box_right_top_01.setVisibility(View.VISIBLE);
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }

            }
        };
        CallingActivity.callactivity_handler_s.post(myRunnable);
    }

    // actions to take when a call ends by:
    // a) us ending the call
    // b) the other party ending the call
    static void on_call_ended_actions()
    {
        // KHANDAQ (#6): stop the video render thread + drop any queued frame so nothing draws into a
        // recycled bitmap after the call ends.
        try
        {
            MainActivity.stopVideoRenderThread();
        }
        catch (Throwable ignored)
        {
        }
        try
        {
            close_calling_activity();
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
    }

    // ------------ H264 EN-coder ------------
    // ------------ H264 EN-coder ------------
    // ------------ H264 EN-coder ------------

    /* Use this method to provide YUV420 buffers for encoding */
    static class h264_encoder_output_data
    {
        byte[] data;
        int data_len;
        byte[] sps_pps;
        long pts;
    }

    public static void feed_h264_encoder(final byte[] buf, int frame_width_px, int frame_height_px, long pts)
    {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.LOLLIPOP)
        {
/*
            int v_bitrate_bps = VIDEO_ENCODER_MAX_BITRATE_LOW * 1000;

            if (quality_slider_position == 2)
            {
                v_bitrate_bps = VIDEO_ENCODER_MAX_BITRATE_HIGH * 1000;
            }
            else if (quality_slider_position == 1)
            {
                v_bitrate_bps = VIDEO_ENCODER_MAX_BITRATE_MED * 1000;
            }

*/
            final int v_bitrate_bps = (int) Callstate.video_bitrate * 1000;

            reconfigure_h264_encoder(v_bitrate_bps, frame_width_px, frame_height_px);

            /* Find an unallocated input buffer to store food */
            try
            {
                final int inputBufferIndex = mEncoder.dequeueInputBuffer(
                        BUFFER_DEQUEUE_FEEDER_TIMEOUT_US); // This method will return immediately if timeoutUs == 0
                if (inputBufferIndex >= 0)
                {
                    /* Get input buffer and fill it with our input */
                    ByteBuffer inputBuffer = mEncoder.getInputBuffer(inputBufferIndex);
                    inputBuffer.clear();
                    inputBuffer.put(buf);
                    /* Enqueue buffer */
                    // Log.d(TAG, "feed_h264_encoder:Enqueued input index: " + inputBufferIndex);

                    final long ptsUsec = computePresentationTime(pts);
                    mEncoder.queueInputBuffer(inputBufferIndex, 0, buf.length, ptsUsec, 0);
                }
            }
            catch (Exception e)
            {
                Log.d(TAG, "feed_h264_encoder:Get free buffer failed");
            }
        }
        else
        {
            // TODO: do something here?
        }
    }

    public static h264_encoder_output_data fetch_from_h264_encoder()
    {
        h264_encoder_output_data ret = new h264_encoder_output_data();
        ret.data = null;
        ret.data_len = 0;
        ret.sps_pps = null;

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.LOLLIPOP)
        {
            final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            int encoderStatus = MediaCodec.INFO_TRY_AGAIN_LATER;

            try
            {
                if (mEncoder == null)
                {
                    return ret;
                }
                encoderStatus = mEncoder.dequeueOutputBuffer(info,
                                                             BUFFER_DEQUEUE_TIMEOUT_US); // Dequeue an output buffer, block at most "timeoutUs" microseconds.
            }
            catch (Exception e)
            {
                // e.printStackTrace();
                return ret;
            }

            if (encoderStatus == MediaCodec.INFO_TRY_AGAIN_LATER)
            {
                // no output available yet
                // Log.d(TAG, "fetch_from_h264_encoder:no output from encoder available");
                return ret;
            }
            else if (encoderStatus == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED)
            {
                // not expected for an encoder
                // Log.d(TAG, "fetch_from_h264_encoder:old_format: " + video_encoder_format);
                final MediaFormat newFormat = mEncoder.getOutputFormat();
                // Log.d(TAG, "fetch_from_h264_encoder:new_format: " + newFormat);
                //**//ByteBuffer csd0 = newFormat.getByteBuffer("csd-0");
                //**//ByteBuffer csd1 = newFormat.getByteBuffer("csd-1");
                // System.out.println("fetch_from_h264_encoder:csd-0:len=" + csd0.limit());
                // System.out.println("fetch_from_h264_encoder:csd-1:len=" + csd1.limit());

                video_encoder_format = newFormat;

                return ret;
            }
            else if (encoderStatus < 0)
            {
                // Log.d(TAG,
                //      "fetch_from_h264_encoder:unexpected result from encoder.dequeueOutputBuffer: " + encoderStatus);
                return ret;
            }
            else // encoderStatus >= 0
            {
                /* Compressed frame is ready! */
                final ByteBuffer compressed = mEncoder.getOutputBuffer(encoderStatus);
                if (compressed == null)
                {
                    // Log.d(TAG, "fetch_from_h264_encoder:encoderOutputBuffer " + encoderStatus + " was null");
                    return ret;
                }
                else
                {
                    // Log.d(TAG, "fetch_from_h264_encoder:Dequeue output index: " + encoderStatus);
                    // It's usually necessary to adjust the ByteBuffer values to match BufferInfo.
                    compressed.position(info.offset);
                    compressed.limit(info.offset + info.size);
                    /* Copy to byte array for further processing */
                    ret.data_len = compressed.remaining();

                    if (arr_h264_enc == null)
                    {
                        arr_h264_enc = new byte[ret.data_len];
                    }
                    else if (arr_h264_enc.length < ret.data_len)
                    {
                        arr_h264_enc = new byte[ret.data_len];
                    }
                    compressed.get(arr_h264_enc, 0, ret.data_len);
                    compressed.position(info.offset);

                    if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0)
                    {
                        // Codec config info.  Only expected on first packet.  One way to
                        // handle this is to manually stuff the data into the MediaFormat
                        // and pass that to configure().  We do that here to exercise the API.
                        //**// MediaFormat video_encoder_format = MediaFormat.createVideoFormat(MIME_TYPE, mWidth, mHeight);
                        //**// video_encoder_format.setByteBuffer("csd-0", compressed);
                        //
                        // --> "csd-0" or SPS/PPS data
                        //
                        ret.sps_pps = arr_h264_enc;
                        //System.out.println(
                        //        "fetch_from_h264_encoder:SPS_PPS:len=" + arr.length + " data=" + arr.toString());
                    }
                    else
                    {
                        // Get a decoder input buffer, blocking until it's available.
                    }

                    /* Release MediaCodec buffer */
                    mEncoder.releaseOutputBuffer(encoderStatus, false);
                    ret.data = arr_h264_enc;
                    ret.pts = (info.presentationTimeUs / 1000);
                    return ret;
                }
            }
        }
        else
        {
            // TODO: do something here?
        }

        return ret;
    }

    /**
     * Generates the presentation time for frame N, in microseconds.
     */
    private static long computePresentationTime(long ts)
    {
        return (System.currentTimeMillis() * 1000) + 10;
    }

    static void reconfigure_h264_encoder(int bitrate_bits_per_second, int width, int height)
    {
        if ((video_encoder_width == width) && (video_encoder_height == height) &&
            (v_bitrate_bits_per_second != bitrate_bits_per_second))
        {
            try
            {
                // change encoder bitrate only every x seconds max.
                if ((encode_last_v_bitrate_change + 1000) < System.currentTimeMillis())
                {
                    encode_last_v_bitrate_change = System.currentTimeMillis();
                    v_bitrate_bits_per_second = bitrate_bits_per_second;
                    if (bitrate_bits_per_second >= 150)
                    {
                        Bundle bitrate_new = new Bundle();
                        video_encoder_format.setInteger(MediaFormat.KEY_BIT_RATE, v_bitrate_bits_per_second);
                        bitrate_new.putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, v_bitrate_bits_per_second);
                        mEncoder.setParameters(bitrate_new);
                    }
                }
            }
            catch (Exception e)
            {
            }
        }
        else
        {
            if ((video_encoder_width != width) || (video_encoder_height != height) ||
                (v_bitrate_bits_per_second != bitrate_bits_per_second))
            {
                releaseEncoder();
                video_encoder_width = width;
                video_encoder_height = height;
                v_bitrate_bits_per_second = bitrate_bits_per_second;
                // Log.d(TAG, "reconfigure_h264_encoder:vbrate: " + v_bitrate_bits_per_second);
                prepareEncoder();
            }
        }
    }

    /**
     * Configures the H264 encoder
     */
    static void prepareEncoder()
    {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR2)
        {

            /**
             {
             mime=video/avc,
             width=480,
             height=640,
             bitrate=120000,
             max-bitrate=120000,
             frame-rate=25,
             opaque_handle=0,
             csd-0=java.nio.HeapByteBuffer[pos=0 lim=13 cap=13]
             csd-1=java.nio.HeapByteBuffer[pos=0 lim=8 cap=8],
             vendor.rtc-ext-enc-base-layer-pid=0,
             vendor.rtc-ext-enc-bitrate-mode=120000,
             vendor.rtc-ext-enc-caps-ltr.max-count=4,
             vendor.rtc-ext-enc-caps-preprocess.max-downscale-factor=0,
             vendor.rtc-ext-enc-caps-preprocess.rotation=0,
             vendor.rtc-ext-enc-caps-temporal-layers.max-b-count=6,
             vendor.rtc-ext-enc-caps-temporal-layers.max-p-count=7,
             vendor.rtc-ext-enc-caps-vt-driver-version.number=180315
             vendor.rtc-ext-enc-custom-profile-level.level=1,
             vendor.rtc-ext-enc-custom-profile-level.profile=1,
             vendor.rtc-ext-enc-low-latency.enable=0,
             vendor.rtc-ext-enc-ltr-count.num-ltr-frames=0,
             vendor.rtc-ext-enc-sar.height=0,
             vendor.rtc-ext-enc-sar.width=0,
             vendor.rtc-ext-enc-slice.spacing=0,
             vendor.sec-ext-enc-qp-range.B-maxQP=50,
             vendor.sec-ext-enc-qp-range.B-minQP=5,
             vendor.sec-ext-enc-qp-range.I-maxQP=50,
             vendor.sec-ext-enc-qp-range.I-minQP=5,
             vendor.sec-ext-enc-qp-range.P-maxQP=50,
             vendor.sec-ext-enc-qp-range.P-minQP=5,
             }
             *
             */

            mBufferInfo = new MediaCodec.BufferInfo();
            Log.d(TAG, "prepareEncoder:before:w,h:" + video_encoder_width + "," + video_encoder_height);
            video_encoder_format = MediaFormat.createVideoFormat(MIME_TYPE, video_encoder_width, video_encoder_height);
            Log.d(TAG, "prepareEncoder:after:w,h:" + video_encoder_width + "," + video_encoder_height);

            try
            {
                mEncoder = MediaCodec.createEncoderByType(MIME_TYPE);
                Log.d(TAG, "prepareEncoder:SUCCESS: " + mEncoder.getCodecInfo());
            }
            catch (IOException e)
            {
                e.printStackTrace();
                Log.d(TAG, "prepareEncoder:EE1: " + e.getMessage());
            }

            // video_encoder_format.setInteger(MediaFormat.KEY_COLOR_STANDARD, COLOR_STANDARD_BT601_PAL);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M)
            {
                video_encoder_format.setInteger(MediaFormat.KEY_PRIORITY, 0); // 0: realtime priority
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M)
            {
                //++//video_encoder_format.setInteger(MediaFormat.KEY_OPERATING_RATE, 25);
            }
            // -----------------------------------------------------------------------------
            // HINT: https://stackoverflow.com/questions/21284874/illegal-state-exception-when-calling-mediacodec-configure
            video_encoder_format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 0);
            //
            // -----------------------------------------------------------------------------

            // -- vendor extensions --
            // video_encoder_format.setInteger("vendor.rtc-ext-enc-low-latency.enable",1);
            // video_encoder_format.setInteger("vendor.rtc-ext-enc-caps-temporal-layers.max-b-count",1);
            // video_encoder_format.setInteger("vendor.rtc-ext-enc-caps-temporal-layers.max-p-count",1);
            // -- vendor extensions --

            video_encoder_format.setInteger(MediaFormat.KEY_BIT_RATE, v_bitrate_bits_per_second);

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP)
            {
                video_encoder_format.setInteger(MediaFormat.KEY_BITRATE_MODE,
                                                MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR);
            }

            video_encoder_format.setInteger(MediaFormat.KEY_FRAME_RATE, FRAME_RATE);
            video_encoder_format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, IFRAME_INTERVAL_START);

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP)
            {
                video_encoder_format.setInteger(MediaFormat.KEY_PROFILE,
                                                MediaCodecInfo.CodecProfileLevel.AVCProfileHigh);
                video_encoder_format.setInteger(MediaFormat.KEY_LEVEL,
                                                MediaCodecInfo.CodecProfileLevel.AVCLevel31);
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N)
            {
                if (PREF__h264_encoder_use_intra_refresh)
                {
                    video_encoder_format.setInteger(MediaFormat.KEY_INTRA_REFRESH_PERIOD, 5);
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            {
                video_encoder_format.setInteger(MediaFormat.KEY_LATENCY, 1);
            }

            Log.d(TAG, "prepareEncoder:video_encoder_format: " + video_encoder_format);


            MediaCodecInfo.CodecCapabilities capabilities = mEncoder.getCodecInfo().getCapabilitiesForType(MIME_TYPE);
            int selectedColorFormat = 0;

            for (int i = 0; i < capabilities.colorFormats.length && selectedColorFormat == 0; i++)
            {
                int format = capabilities.colorFormats[i];
                switch (format)
                {
                    case MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar:
                        selectedColorFormat = format;
                        HelperGeneric.logI(TAG, "prepareEncoder:1a:using format [" + i + "] " + format);
                        break;
                    default:
                        HelperGeneric.logI(TAG, "prepareEncoder:1a:Unsupported color format [" + i + "] " + format);
                        break;
                }
            }

            for (int i = 0; i < capabilities.colorFormats.length && selectedColorFormat == 0; i++)
            {
                int format = capabilities.colorFormats[i];
                switch (format)
                {
                    case MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible:
                        selectedColorFormat = format;
                        HelperGeneric.logI(TAG, "prepareEncoder:1b:using format [" + i + "] " + format);
                        break;
                    default:
                        HelperGeneric.logI(TAG, "prepareEncoder:1b:Unsupported color format [" + i + "] " + format);
                        break;
                }
            }

            for (int i = 0; i < capabilities.colorFormats.length && selectedColorFormat == 0; i++)
            {
                int format = capabilities.colorFormats[i];
                switch (format)
                {
                    case MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar:
                    case MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420PackedPlanar:
                    case MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420PackedSemiPlanar:
                    case MediaCodecInfo.CodecCapabilities.COLOR_TI_FormatYUV420PackedSemiPlanar:
                    case MediaCodecInfo.CodecCapabilities.COLOR_QCOM_FormatYUV420SemiPlanar:
                        selectedColorFormat = format;
                        HelperGeneric.logI(TAG, "prepareEncoder:2:using format [" + i + "] " + format);
                        break;
                    default:
                        HelperGeneric.logI(TAG, "prepareEncoder:2:Unsupported color format [" + i + "] " + format);
                        break;
                }
            }

            if (selectedColorFormat != 0)
            {
                video_encoder_format.setInteger(MediaFormat.KEY_COLOR_FORMAT, selectedColorFormat);

            }
            else
            {
                video_encoder_format.setInteger(MediaFormat.KEY_COLOR_FORMAT,
                                                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
            }

            // *************** //
            // *************** //
            // *************** //
            // *** // video_encoder_format.setInteger(MediaFormat.KEY_ROTATION, 90);
            // *************** //
            // *************** //
            // *************** //


            HelperGeneric.logI(TAG, "prepareEncoder:mEncoder.getName=" + mEncoder.getName());

            mEncoder.configure(video_encoder_format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            mEncoder.start();

        }
    }

    /**
     * Extracts all pending data from the encoder.
     */
    private static void drainEncoder()
    {
        final int TIMEOUT_USEC = 0;
        Log.d(TAG, "drainEncoder:start");

        ByteBuffer[] encoderOutputBuffers = mEncoder.getOutputBuffers();
        while (true)
        {
            int encoderStatus = MediaCodec.INFO_TRY_AGAIN_LATER;

            try
            {
                encoderStatus = mEncoder.dequeueOutputBuffer(mBufferInfo, TIMEOUT_USEC);
            }
            catch (IllegalStateException e)
            {
                Log.d(TAG, "drainEncoder:dequeueOutputBuffer:EE:" + e.getMessage());
            }

            if (encoderStatus == MediaCodec.INFO_TRY_AGAIN_LATER)
            {
                break;      // out of while
            }
            else if (encoderStatus == MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED)
            {
                // not expected for an encoder
                encoderOutputBuffers = mEncoder.getOutputBuffers();
            }
            else if (encoderStatus == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED)
            {
                // should happen before receiving buffers, and should only happen once
                MediaFormat newFormat = mEncoder.getOutputFormat();
                Log.d(TAG, "drainEncoder:encoder output video_encoder_format changed: " + newFormat);
            }
            else if (encoderStatus < 0)
            {
                Log.w(TAG, "drainEncoder:unexpected result from encoder.dequeueOutputBuffer: " + encoderStatus);
                // let's ignore it
            }
            else
            {
                ByteBuffer encodedData = encoderOutputBuffers[encoderStatus];
                if (encodedData == null)
                {
                    throw new RuntimeException("drainEncoder:encoderOutputBuffer " + encoderStatus + " was null");
                }

                if ((mBufferInfo.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0)
                {
                    // The codec config data was pulled out and fed to the muxer when we got
                    // the INFO_OUTPUT_FORMAT_CHANGED status.  Ignore it.
                    Log.d(TAG, "drainEncoder:ignoring BUFFER_FLAG_CODEC_CONFIG");
                    mBufferInfo.size = 0;
                }

                if (mBufferInfo.size != 0)
                {
                    // adjust the ByteBuffer values to match BufferInfo (not needed?)
                    encodedData.position(mBufferInfo.offset);
                    encodedData.limit(mBufferInfo.offset + mBufferInfo.size);
                    Log.d(TAG, "sent " + mBufferInfo.size + " bytes to muxer");
                }

                mEncoder.releaseOutputBuffer(encoderStatus, false);

                if ((mBufferInfo.flags & BUFFER_FLAG_END_OF_STREAM) != 0)
                {
                    Log.w(TAG, "drainEncoder:reached end of stream unexpectedly");
                    break;      // out of while
                }
            }
        }
    }

    /**
     * Releases encoder resources.  May be called after partial / failed initialization.
     */
    private static void releaseEncoder()
    {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR2)
        {
            Log.d(TAG, "releaseEncoder:start ...");
            if (mEncoder != null)
            {
                try
                {
                    drainEncoder();
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }

                try
                {
                    mEncoder.stop();
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }

                try
                {
                    mEncoder.release();
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }

                mEncoder = null;
                Log.d(TAG, "releaseEncoder:SUCCESS");
            }
            else
            {
                Log.d(TAG, "releaseEncoder:already released");
            }
        }
    }

    // ------------ H264 EN-coder ------------
    // ------------ H264 EN-coder ------------
    // ------------ H264 EN-coder ------------

    static void stop_ringtone()
    {
        try
        {
            if (mMediaPlayer != null)
            {
                mMediaPlayer.stop();
            }
        }
        catch (Exception e)
        {
            // e.printStackTrace();
        }

        try
        {
            if (mMediaPlayer != null)
            {
                mMediaPlayer.release();
            }
        }
        catch (Exception e)
        {
            // e.printStackTrace();
        }
        // KHANDAQ: null out so a leaked looping player can't survive an un-stoppable reference.
        mMediaPlayer = null;
    }

    void start_ringtone()
    {
        try
        {
            // KHANDAQ (ringtone fix): kill any previous looping player first. Without this guard a
            // second onCreate (rotation/theme-change/double launch path) leaked a new looping
            // MediaPlayer while the old one kept playing and became un-stoppable -> the reported
            // "several ringtones at once / noise".
            stop_ringtone();

            final AudioManager audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            if (audioManager != null
                    && audioManager.getRingerMode() != AudioManager.RINGER_MODE_SILENT
                    && audioManager.getStreamVolume(AudioManager.STREAM_RING) != 0)
            {
                Uri ringtone_uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
                mMediaPlayer = new MediaPlayer();
                mMediaPlayer.setDataSource(getApplicationContext(), ringtone_uri);
                // KHANDAQ (ringtone fix): play as a real RINGTONE, not a media melody.
                // setAudioStreamType(STREAM_RING) is a deprecated shim that on Android 8+/Samsung still
                // tags the content as MUSIC -> routed on the media path (wrong volume, ducking, ignores
                // the ringer profile) = the reported "sounds like a normal melody, not a ringtone".
                // AudioAttributes(USAGE_NOTIFICATION_RINGTONE) makes the OS treat it as the ringtone.
                mMediaPlayer.setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build());
                mMediaPlayer.setLooping(true);
                mMediaPlayer.prepare();
                mMediaPlayer.start();
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
    }
}
