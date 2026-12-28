package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.SharedPreferences;

import static com.zoffcc.applications.trifa.MainActivity.FRAME_SIZE_FIXED;
import static com.zoffcc.applications.trifa.MainActivity.MIN_AUDIO_SAMPLINGRATE_OUT;
import static com.zoffcc.applications.trifa.MainActivity.PREF__UV_reversed;
import static com.zoffcc.applications.trifa.MainActivity.PREF__U_keep_nospam;
import static com.zoffcc.applications.trifa.MainActivity.PREF__X_audio_play_buffer_custom;
import static com.zoffcc.applications.trifa.MainActivity.PREF__X_audio_recording_frame_size;
import static com.zoffcc.applications.trifa.MainActivity.PREF__X_battery_saving_mode;
import static com.zoffcc.applications.trifa.MainActivity.PREF__X_battery_saving_timeout;
import static com.zoffcc.applications.trifa.MainActivity.PREF__X_eac_delay_ms;
import static com.zoffcc.applications.trifa.MainActivity.PREF__X_misc_button_enabled;
import static com.zoffcc.applications.trifa.MainActivity.PREF__X_zoom_incoming_video;
import static com.zoffcc.applications.trifa.MainActivity.PREF__allow_file_sharing_to_trifa_via_intent;
import static com.zoffcc.applications.trifa.MainActivity.PREF__allow_open_encrypted_file_via_intent;
import static com.zoffcc.applications.trifa.MainActivity.PREF__allow_screen_off_in_audio_call;
import static com.zoffcc.applications.trifa.MainActivity.PREF__attachment_download_mode;
import static com.zoffcc.applications.trifa.MainActivity.PREF__camera_get_preview_format;
import static com.zoffcc.applications.trifa.MainActivity.PREF__compact_chatlist;
import static com.zoffcc.applications.trifa.MainActivity.PREF__compact_friendlist;
import static com.zoffcc.applications.trifa.MainActivity.PREF__conference_show_system_messages;
import static com.zoffcc.applications.trifa.MainActivity.PREF__force_udp_only;
import static com.zoffcc.applications.trifa.MainActivity.PREF__fps_half;
import static com.zoffcc.applications.trifa.MainActivity.PREF__gainprocessing_active;
import static com.zoffcc.applications.trifa.MainActivity.PREF__global_font_size;
import static com.zoffcc.applications.trifa.MainActivity.PREF__h264_encoder_use_intra_refresh;
import static com.zoffcc.applications.trifa.MainActivity.PREF__hide_living_being_emoji;
import static com.zoffcc.applications.trifa.MainActivity.PREF__higher_audio_quality;
import static com.zoffcc.applications.trifa.MainActivity.PREF__ipv6_enabled;
import static com.zoffcc.applications.trifa.MainActivity.PREF__local_discovery_enabled;
import static com.zoffcc.applications.trifa.MainActivity.PREF__message_paging_num_msgs_per_page;
import static com.zoffcc.applications.trifa.MainActivity.PREF__messageview_paging;
import static com.zoffcc.applications.trifa.MainActivity.PREF__mic_gain_factor_toggle;
import static com.zoffcc.applications.trifa.MainActivity.PREF__min_audio_samplingrate_out;
import static com.zoffcc.applications.trifa.MainActivity.PREF__notification;
import static com.zoffcc.applications.trifa.MainActivity.PREF__notification_level;
import static com.zoffcc.applications.trifa.MainActivity.PREF__notification_sound;
import static com.zoffcc.applications.trifa.MainActivity.PREF__rnnoise_active;
import static com.zoffcc.applications.trifa.MainActivity.PREF__set_fps;
import static com.zoffcc.applications.trifa.MainActivity.PREF__software_echo_cancel;
import static com.zoffcc.applications.trifa.MainActivity.PREF__speakerphone_tweak;
import static com.zoffcc.applications.trifa.MainActivity.PREF__tox_set_do_not_sync_av;
import static com.zoffcc.applications.trifa.MainActivity.PREF__udp_enabled;
import static com.zoffcc.applications.trifa.MainActivity.PREF__use_H264_hw_encoding;
import static com.zoffcc.applications.trifa.MainActivity.PREF__use_incognito_keyboard;
import static com.zoffcc.applications.trifa.MainActivity.PREF__use_native_audio_play;
import static com.zoffcc.applications.trifa.MainActivity.PREF__use_push_service;
import static com.zoffcc.applications.trifa.MainActivity.PREF__use_software_aec;
import static com.zoffcc.applications.trifa.MainActivity.PREF__video_call_quality;
import static com.zoffcc.applications.trifa.MainActivity.PREF__video_cam_resolution;
import static com.zoffcc.applications.trifa.MainActivity.PREF__window_security;
import static com.zoffcc.applications.trifa.MainActivity.PREF_mic_gain_factor;
import static com.zoffcc.applications.trifa.MainActivity.SAMPLE_RATE_FIXED;
import static com.zoffcc.applications.trifa.TRIFAGlobals.GLOBAL_AUDIO_BITRATE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.HIGHER_GLOBAL_AUDIO_BITRATE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.LOWER_GLOBAL_AUDIO_BITRATE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.NORMAL_GLOBAL_AUDIO_BITRATE;

/**
 * KHANDAQ (docs/DESIGN-start-without-screen.md, commit 2): the settings of the main screen, read into its statics in
 * one place, each under its key and with its default as the main screen read it. It read them twice, in
 * onCreateContinue as it was made and in onResume each time it came back, in two blocks that agreed on every key both
 * read: those are {@link #load}. What only onResume read is {@link #loadOnResume}. The proxy is
 * {@link SocksProxy#load}, which every process reads first. The rows of Settings' developer groups are read only where
 * Settings shows them, in a debug build ({@link #developerRowsShown}).
 */
final class AppSettings
{
    private static final String TAG = "trifa.AppSettings";

    /**
     * KHANDAQ (docs/PARITY-settings.md, Differences that stay; 26.12.2026): Settings' developer groups, ! unsafe ! and
     * ! eXperimental ! of pref_general.xml, which only a debug build shows.
     */
    static final String[] DEVELOPER_CATEGORIES = {"cat_dev_unsafe", "cat_dev_experimental"};

    /**
     * Whether the developer groups are shown, and so read: in a debug build. A release shows none of their rows and
     * takes each at its default, whatever value an older version kept, as nothing there can set it back (releases up to
     * 0.2.10 showed them); the kept value stays for the debug builds. Tests set it.
     */
    static boolean developerRowsShown = org.khandaq.messenger.BuildConfig.DEBUG;

    private AppSettings()
    {
    }

    /**
     * The settings both starts of the main screen read, in their order. Four of them are put right once, before they
     * are read: the vibration (KhandaqVibration), the network switches (NetworkDefaults), the choice of downloads
     * (AutoDownloadPreference) and push (PushServicePreference); the old switches of third-party push go.
     */
    static void load(final Context context, final SharedPreferences settings)
    {
        PREF__UV_reversed = settings.getBoolean("video_uv_reversed", true);
        PREF__notification_sound = settings.getBoolean("notifications_new_message_sound", true);
        // KHANDAQ (sounds v2, 30.11): khandaq_vibration, made once from this old switch (docs/SOUNDS.md, rule 12).
        KhandaqVibration.load(settings);
        PREF__notification_level = NotificationPreference.level(settings);
        loadHideLivingBeings(settings);
        // KHANDAQ (X-6, docs/TEXT-FORMATTING.md section 1): Text formatting and Colored names in groups.
        ChatWordsLook.read(settings);
        PREF__notification = settings.getBoolean("notifications_new_message", true);
        PREF__software_echo_cancel = settings.getBoolean("software_echo_cancel", false);
        PREF__fps_half = settings.getBoolean("fps_half", false);
        PREF__h264_encoder_use_intra_refresh = settings.getBoolean("h264_encoder_use_intra_refresh", true);
        PREF__U_keep_nospam = developerRow(settings, "U_keep_nospam", false);
        PREF__set_fps = settings.getBoolean("set_fps", false);
        PREF__conference_show_system_messages = settings.getBoolean("conference_show_system_messages", false);
        PREF__X_battery_saving_mode = developerRow(settings, "X_battery_saving_mode", false);
        PREF__X_misc_button_enabled = developerRow(settings, "X_misc_button_enabled", false);
        // KHANDAQ (task 45, docs/NETWORK.md rule 61): the node and the relay of the debug builds move into the list of
        // the person's own nodes, every start, before a pass or create_tox reads it.
        OwnBootstrapNodesStore.moveOldKeys(settings);
        // KHANDAQ (NET-03, NET-04, batch 0.2.112): Use UDP, Use IPv6 and Find contacts on the local network, read by
        // create_tox (jni-c-toxcore.c) as the core starts. Until this batch the library ran with UDP and the local
        // network whenever no proxy was on, whatever the switches said; NetworkDefaults.takeSwitchesOnce puts both on
        // once, as Khandaq ran (the migration khandaq_ngc_udp_tcp_v3 had written UDP off), before they are read.
        NetworkDefaults.takeSwitchesOnce(settings);
        PREF__local_discovery_enabled = settings.getBoolean(NetworkDefaults.LAN, true);
        PREF__ipv6_enabled = settings.getBoolean(NetworkDefaults.IPV6, true);
        PREF__force_udp_only = settings.getBoolean("force_udp_only", false);
        PREF__use_incognito_keyboard = settings.getBoolean("use_incognito_keyboard", true);
        PREF__speakerphone_tweak = settings.getBoolean("speakerphone_tweak", false);
        PREF__mic_gain_factor_toggle = settings.getBoolean("mic_gain_factor_toggle", false);
        PREF__window_security = settings.getBoolean("window_security", false);
        // KHANDAQ (docs/PARITY-settings.md, A-165; 26.12.2026): not pref_send_read_receipts, the Send read
        // receipts of the old notification screen, which nothing opened from 0.2.10 on and which is gone
        // (G-32): off, as a release up to 0.2.8 could keep it, it held back the receipt of delivery with no way
        // back. The read marks are the row of Settings > Privacy (PrivacyPreference).
        PREF__use_native_audio_play = settings.getBoolean("X_use_native_audio_play", true);
        PREF__use_H264_hw_encoding = settings.getBoolean("use_H264_hw_encoding", false);

        try
        {
            final String timeout = developerRow(settings, "X_battery_saving_timeout", "15");
            if (timeout.compareTo("15") == 0)
            {
                PREF__X_battery_saving_timeout = 15;
            }
            else
            {
                PREF__X_battery_saving_timeout = Integer.parseInt(timeout);
                HelperGeneric.logI(TAG, "PREF__X_battery_saving_timeout:=" + PREF__X_battery_saving_timeout);
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
            PREF__X_battery_saving_timeout = 15;
        }

        // KHANDAQ (NET-03, batch 0.2.112): the library takes Use UDP as set (never through a proxy). NGC public-group
        // discovery (the onion DHT announce-lookup a join by chat ID depends on) needs UDP, and pure-TCP discovery is
        // an unsolved toxcore-level gap: with UDP off, or on a network that blocks it
        // (HelperGroup.maybe_hint_udp_blocked), a join by ID cannot complete and an invitation from a contact is the
        // way in. The migration khandaq_ngc_udp_tcp_v3 that wrote it off, when nothing read it, is taken back once
        // (NetworkDefaults).
        PREF__udp_enabled = settings.getBoolean(NetworkDefaults.UDP, true) ? 1 : 0;

        try
        {
            // KHANDAQ: best-out-of-the-box default: HIGH video-call quality (was Med). Not exposed in the
            // UI, so this is effectively the default for everyone. The network layer still caps the bitrate
            // per connection (Wi-Fi/cellular/3G), so this only raises quality where the link can carry it.
            PREF__video_call_quality = Integer.parseInt(settings.getString("video_call_quality", "2"));
        }
        catch (Exception e)
        {
            e.printStackTrace();
            PREF__video_call_quality = 2;
        }

        try
        {
            // KHANDAQ: best-out-of-the-box default: HIGHEST voice-call audio quality (Opus 64 kbps, was
            // ~20). Tiny bandwidth cost, clearly better call clarity.
            PREF__higher_audio_quality = Integer.parseInt(settings.getString("higher_audio_quality", "2"));
        }
        catch (Exception e)
        {
            e.printStackTrace();
            PREF__higher_audio_quality = 2;
        }

        if (PREF__higher_audio_quality == 2)
        {
            GLOBAL_AUDIO_BITRATE = HIGHER_GLOBAL_AUDIO_BITRATE;
        }
        else if (PREF__higher_audio_quality == 1)
        {
            GLOBAL_AUDIO_BITRATE = NORMAL_GLOBAL_AUDIO_BITRATE;
        }
        else
        {
            GLOBAL_AUDIO_BITRATE = LOWER_GLOBAL_AUDIO_BITRATE;
        }

        try
        {
            if (settings.getString("min_audio_samplingrate_out", "8000").compareTo("Auto") == 0)
            {
                PREF__min_audio_samplingrate_out = 8000;
            }
            else
            {
                PREF__min_audio_samplingrate_out = Integer.parseInt(
                        settings.getString("min_audio_samplingrate_out", "" + MIN_AUDIO_SAMPLINGRATE_OUT));
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
            PREF__min_audio_samplingrate_out = MIN_AUDIO_SAMPLINGRATE_OUT;
        }

        // ------- FIXED -------
        PREF__min_audio_samplingrate_out = SAMPLE_RATE_FIXED;
        // ------- FIXED -------

        try
        {
            PREF__allow_screen_off_in_audio_call = settings.getBoolean("allow_screen_off_in_audio_call", true);
        }
        catch (Exception e)
        {
            e.printStackTrace();
            PREF__allow_screen_off_in_audio_call = true;
        }

        try
        {
            // KHANDAQ (SET-10, docs/LARGE-FILES.md section 2): the three older switches of Advanced go into the one
            // choice, once, before it is read (AutoDownloadPreference.mergeOlderSwitchesOnce).
            AutoDownloadPreference.mergeOlderSwitchesOnce(settings);
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }

        try
        {
            PREF__attachment_download_mode = settings.getInt("attachment_download_mode", 2);
        }
        catch (Exception e)
        {
            e.printStackTrace();
            PREF__attachment_download_mode = 2;
        }

        try
        {
            PREF__X_zoom_incoming_video = developerRow(settings, "X_zoom_incoming_video", false);
        }
        catch (Exception e)
        {
            e.printStackTrace();
            PREF__X_zoom_incoming_video = false;
        }

        try
        {
            PREF__X_audio_recording_frame_size = Integer.parseInt(
                    developerRow(settings, "X_audio_recording_frame_size", "" + FRAME_SIZE_FIXED));
        }
        catch (Exception e)
        {
            e.printStackTrace();
            PREF__X_audio_recording_frame_size = FRAME_SIZE_FIXED;
        }

        // ------- FIXED -------
        PREF__X_audio_recording_frame_size = FRAME_SIZE_FIXED;
        // ------- FIXED -------

        try
        {
            // KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8): Camera quality is HD, the default, or Full HD
            // ("2", as before VI2). Standard ("0") went: a kept one, as any value that cannot be read, is HD, in the
            // list of Settings too.
            final String camera = settings.getString("video_cam_resolution", String.valueOf(CameraQuality.HD));
            PREF__video_cam_resolution = CameraQuality.choice(camera);
            if (!String.valueOf(PREF__video_cam_resolution).equals(camera))
            {
                settings.edit().putString("video_cam_resolution", String.valueOf(PREF__video_cam_resolution)).apply();
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
            PREF__video_cam_resolution = CameraQuality.HD;
        }

        HelperGeneric.applyGlobalVideoBitrateFromPrefs(context);

        // KHANDAQ (task 16, stage 4): the text size belongs to the profile (ProfileAppearance); global_font_size is
        // read once into it and never again. The older layouts take the old size nearest to the profile's.
        PREF__global_font_size = KqTypeScale.androidStep(ProfileAppearance.messageSize());

        PREF__camera_get_preview_format = settings.getString("camera_get_preview_format", "YV12");

        try
        {
            PREF__compact_friendlist = settings.getBoolean("compact_friendlist", false);
        }
        catch (Exception e)
        {
            e.printStackTrace();
            PREF__compact_friendlist = false;
        }

        try
        {
            PREF__allow_file_sharing_to_trifa_via_intent = settings.getBoolean("allow_file_sharing_to_trifa_via_intent",
                                                                               true);
        }
        catch (Exception e)
        {
            e.printStackTrace();
            PREF__allow_file_sharing_to_trifa_via_intent = true;
        }

        try
        {
            PREF__allow_open_encrypted_file_via_intent = settings.getBoolean("allow_open_encrypted_file_via_intent",
                                                                             false);
        }
        catch (Exception e)
        {
            e.printStackTrace();
            PREF__allow_open_encrypted_file_via_intent = false;
        }

        PREF__compact_chatlist = true;

        // KHANDAQ (NOT-03, docs/WAKE.md A3, 15.12.2026): the two old switches of third-party push relays (ntfy and
        // UnifiedPush, Mozilla) turn nothing on any more; a value an older version or a restore left is removed.
        PushUrlValidator.forgetOldThirdPartySwitches(settings);

        try
        {
            PREF__use_push_service = PushServicePreference.load(settings);
        }
        catch (Exception e)
        {
            e.printStackTrace();
            PREF__use_push_service = PushServicePreference.DEFAULT;
        }

        try
        {
            PREF__gainprocessing_active = settings.getBoolean("gainprocessing_active", true);
        }
        catch (Exception e)
        {
            e.printStackTrace();
            PREF__gainprocessing_active = true;
        }

        try
        {
            PREF__rnnoise_active = settings.getBoolean("rnnoise_active", true);
        }
        catch (Exception e)
        {
            e.printStackTrace();
            PREF__rnnoise_active = true;
        }

        try
        {
            PREF__use_software_aec = settings.getBoolean("aec_active", true);
        }
        catch (Exception e)
        {
            e.printStackTrace();
            PREF__use_software_aec = true;
        }
    }

    /**
     * What only onResume read, after {@link #load}: the sync of audio and video, the delay of the echo canceller, the
     * paging of a chat (read, then turned off), the play buffer and the gain of the microphone.
     */
    static void loadOnResume(final SharedPreferences settings)
    {
        PREF__tox_set_do_not_sync_av = developerRow(settings, "X_tox_set_do_not_sync_av", false);

        try
        {
            PREF__X_eac_delay_ms = Integer.parseInt(developerRow(settings, "X_eac_delay_ms_2", "80"));
        }
        catch (Exception e)
        {
            PREF__X_eac_delay_ms = 80;
            e.printStackTrace();
        }

        try
        {
            int temp = Integer.parseInt(settings.getString("message_paging_num_msgs_per_page", "50"));

            // HINT: sanity check pref value
            if ((temp < 0) || (temp > 999))
            {
                temp = 50;
            }

            PREF__message_paging_num_msgs_per_page = temp;

            if (PREF__message_paging_num_msgs_per_page == 0)
            {
                PREF__messageview_paging = false;
            }
            else
            {
                PREF__messageview_paging = true;
            }
        }
        catch (Exception e)
        {
            PREF__message_paging_num_msgs_per_page = 50;
            PREF__messageview_paging = true;
            e.printStackTrace();
        }

        // HINT: disable paging for now!!!!!!!!!!!!
        // HINT: disable paging for now!!!!!!!!!!!!
        // HINT: disable paging for now!!!!!!!!!!!!
        PREF__message_paging_num_msgs_per_page = 0;
        PREF__messageview_paging = false;
        // HINT: disable paging for now!!!!!!!!!!!!
        // HINT: disable paging for now!!!!!!!!!!!!
        // HINT: disable paging for now!!!!!!!!!!!!

        try
        {
            PREF__X_audio_play_buffer_custom = Integer.parseInt(
                    developerRow(settings, "X_audio_play_buffer_custom", "0"));
        }
        catch (Exception e)
        {
            PREF__X_audio_play_buffer_custom = 0;
            e.printStackTrace();
        }

        try
        {
            PREF_mic_gain_factor = (float) (settings.getInt("mic_gain_factor", 1));
            HelperGeneric.logI(TAG, "PREF_mic_gain_factor:1=" + PREF_mic_gain_factor);
            // PREF_mic_gain_factor = PREF_mic_gain_factor + 1.0f;

            if (PREF_mic_gain_factor < 1.0f)
            {
                PREF_mic_gain_factor = 1.0f;
            }
            else if (PREF_mic_gain_factor > 30.0f)
            {
                PREF_mic_gain_factor = 30.0f;
            }
            HelperGeneric.logI(TAG, "PREF_mic_gain_factor:2=" + PREF_mic_gain_factor);
        }
        catch (Exception e)
        {
            PREF_mic_gain_factor = 1.0f;
            HelperGeneric.logI(TAG, "PREF_mic_gain_factor:E=" + PREF_mic_gain_factor);
            e.printStackTrace();
        }
    }

    /**
     * Hide emoji of living beings. MainApplication and MainActivity.onCreate read it as well, each before it installs
     * the emoji: the categories there are made once.
     */
    static void loadHideLivingBeings(final SharedPreferences settings)
    {
        PREF__hide_living_being_emoji = settings.getBoolean("hide_living_being_emoji", false);
        // KHANDAQ (task 27): what draws reads it there (docs/DESIGN-emoji.md).
        KhandaqEmojiShown.setHidesLivingBeings(PREF__hide_living_being_emoji);
    }

    /**
     * A switch of the developer groups: as kept where they are shown ({@link #developerRowsShown}), at its default
     * where they are not.
     */
    private static boolean developerRow(final SharedPreferences settings, final String key, final boolean byDefault)
    {
        return developerRowsShown ? settings.getBoolean(key, byDefault) : byDefault;
    }

    /** A row of the developer groups kept as text, a number or a choice: the same. */
    private static String developerRow(final SharedPreferences settings, final String key, final String byDefault)
    {
        return developerRowsShown ? settings.getString(key, byDefault) : byDefault;
    }
}
