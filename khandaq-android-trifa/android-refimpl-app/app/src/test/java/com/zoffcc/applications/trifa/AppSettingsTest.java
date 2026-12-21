package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

import static com.zoffcc.applications.trifa.SettingsParitySource.body;
import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (docs/DESIGN-start-without-screen.md, commit 2 and section 11): every setting the main screen read in its two
 * blocks, onCreateContinue and onResume, read in AppSettings now: under its key, with the default it had there, and
 * with the fallback, the limit or the fixed value it had. The two blocks agreed on every key both read.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class AppSettingsTest
{
    /** The switches both blocks read: key, static of MainActivity, default. */
    private static final Object[][] SWITCHES = {
            {"video_uv_reversed", "PREF__UV_reversed", true},
            {"notifications_new_message_sound", "PREF__notification_sound", true},
            {"hide_living_being_emoji", "PREF__hide_living_being_emoji", false},
            {"notifications_new_message", "PREF__notification", true},
            {"software_echo_cancel", "PREF__software_echo_cancel", false},
            {"fps_half", "PREF__fps_half", false},
            {"h264_encoder_use_intra_refresh", "PREF__h264_encoder_use_intra_refresh", true},
            {"U_keep_nospam", "PREF__U_keep_nospam", false},
            {"set_fps", "PREF__set_fps", false},
            {"conference_show_system_messages", "PREF__conference_show_system_messages", false},
            {"X_battery_saving_mode", "PREF__X_battery_saving_mode", false},
            {"X_misc_button_enabled", "PREF__X_misc_button_enabled", false},
            {NetworkDefaults.LAN, "PREF__local_discovery_enabled", true},
            {NetworkDefaults.IPV6, "PREF__ipv6_enabled", true},
            {"force_udp_only", "PREF__force_udp_only", false},
            {"use_incognito_keyboard", "PREF__use_incognito_keyboard", true},
            {"speakerphone_tweak", "PREF__speakerphone_tweak", false},
            {"mic_gain_factor_toggle", "PREF__mic_gain_factor_toggle", false},
            {"window_security", "PREF__window_security", false},
            {"pref_send_read_receipts", "PREF__send_read_receipts", true},
            {"X_use_native_audio_play", "PREF__use_native_audio_play", true},
            {"use_H264_hw_encoding", "PREF__use_H264_hw_encoding", false},
            {"allow_screen_off_in_audio_call", "PREF__allow_screen_off_in_audio_call", true},
            {"X_zoom_incoming_video", "PREF__X_zoom_incoming_video", false},
            {"compact_friendlist", "PREF__compact_friendlist", false},
            {"allow_file_sharing_to_trifa_via_intent", "PREF__allow_file_sharing_to_trifa_via_intent", true},
            {"allow_open_encrypted_file_via_intent", "PREF__allow_open_encrypted_file_via_intent", false},
            {"gainprocessing_active", "PREF__gainprocessing_active", true},
            {"rnnoise_active", "PREF__rnnoise_active", true},
            {"aec_active", "PREF__use_software_aec", true},
    };

    /** The numbers both blocks read, kept as text: key, static, default, another value kept, the number it gives. */
    private static final Object[][] NUMBERS = {
            {"X_battery_saving_timeout", "PREF__X_battery_saving_timeout", 15, "30", 30},
            {"video_call_quality", "PREF__video_call_quality", 2, "1", 1},
            {"higher_audio_quality", "PREF__higher_audio_quality", 2, "0", 0},
            {"video_cam_resolution", "PREF__video_cam_resolution", 0, "1", 1},
    };

    /** What else both blocks set with nothing kept: static, value. */
    private static final Object[][] OTHERS = {
            {"PREF__attachment_download_mode", 2},
            {"PREF__udp_enabled", 1},
            {"PREF__camera_get_preview_format", "YV12"},
            {"PREF__notification_level", NotifyLevel.NORMAL},
            // Made from the old switch, on by default (KhandaqVibration).
            {"PREF__notification_vibrate", true},
            {"PREF__use_push_service", true},
            {"PREF__compact_chatlist", true},
            {"PREF__min_audio_samplingrate_out", MainActivity.SAMPLE_RATE_FIXED},
    };

    /** What only onResume read: static, default. */
    private static final Object[][] ON_RESUME = {
            {"PREF__tox_set_do_not_sync_av", false},
            {"PREF__X_eac_delay_ms", 80},
            {"PREF__message_paging_num_msgs_per_page", 0},
            {"PREF__messageview_paging", false},
            {"PREF__X_audio_play_buffer_custom", 0},
            {"PREF_mic_gain_factor", 1.0f},
    };

    /** The values of the statics AppSettings writes, put back after each test: other tests of this JVM read them. */
    private final List<Object[]> kept = new ArrayList<>();
    private SharedPreferences settings;

    @Before
    public void setUp() throws Exception
    {
        final Class<?>[] owners = {MainActivity.class, TRIFAGlobals.class, Callstate.class, KhandaqVibration.class,
                                   ChatWordsLook.class, KhandaqEmojiShown.class};
        for (final Class<?> owner : owners)
        {
            for (final Field f : owner.getDeclaredFields())
            {
                final int m = f.getModifiers();
                final boolean written = (owner != MainActivity.class) || f.getName().startsWith("PREF_");
                if (Modifier.isStatic(m) && !Modifier.isFinal(m) && written)
                {
                    f.setAccessible(true);
                    kept.add(new Object[]{f, f.get(null)});
                }
            }
        }
        settings = PreferenceManager.getDefaultSharedPreferences(RuntimeEnvironment.getApplication());
        settings.edit().clear().commit();
    }

    @After
    public void tearDown() throws Exception
    {
        settings.edit().clear().commit();
        for (final Object[] k : kept)
        {
            ((Field) k[0]).set(null, k[1]);
        }
    }

    @Test
    public void every_setting_has_the_default_it_had_in_both_blocks() throws Exception
    {
        sentinels();
        AppSettings.load(RuntimeEnvironment.getApplication(), settings);
        for (final Object[] s : SWITCHES)
        {
            assertEquals((String) s[0], s[2], get((String) s[1]));
        }
        for (final Object[] n : NUMBERS)
        {
            assertEquals((String) n[0], n[2], get((String) n[1]));
        }
        for (final Object[] o : OTHERS)
        {
            assertEquals((String) o[0], o[1], get((String) o[0]));
        }
        assertEquals(MainActivity.FRAME_SIZE_FIXED, get("PREF__X_audio_recording_frame_size"));
        assertEquals(KqTypeScale.androidStep(ProfileAppearance.messageSize()), get("PREF__global_font_size"));
        assertEquals(TRIFAGlobals.HIGHER_GLOBAL_AUDIO_BITRATE, TRIFAGlobals.GLOBAL_AUDIO_BITRATE);
        assertEquals(HelperGeneric.videoStartBitrate(RuntimeEnvironment.getApplication()),
                     TRIFAGlobals.GLOBAL_VIDEO_BITRATE);
        assertFalse(KhandaqEmojiShown.hidesLivingBeings());
        assertTrue(ChatWordsLook.coloredNamesInGroups());
        for (final Object[] r : ON_RESUME)
        {
            assertEquals("only onResume reads " + r[0], sentinel(r[1]), get((String) r[0]));
        }
    }

    @Test
    public void every_setting_is_read_under_its_own_key() throws Exception
    {
        // The first start puts right what is put right once; the person's choices come after it.
        AppSettings.load(RuntimeEnvironment.getApplication(), settings);
        final SharedPreferences.Editor chosen = settings.edit();
        for (final Object[] s : SWITCHES)
        {
            chosen.putBoolean((String) s[0], !((Boolean) s[2]));
        }
        for (final Object[] n : NUMBERS)
        {
            chosen.putString((String) n[0], (String) n[3]);
        }
        chosen.putInt("attachment_download_mode", 0)
              .putBoolean(NetworkDefaults.UDP, false)
              .putString("camera_get_preview_format", "NV21")
              .putInt(NotificationPreference.KEY_LEVEL, NotifyLevel.OFF)
              .putString(KhandaqVibration.KEY, KhandaqVibration.NEVER)
              .putBoolean(PushServicePreference.KEY, false)
              .putBoolean(ChatWordsLook.PREF_COLORED_NAMES, false)
              .commit();
        sentinels();
        AppSettings.load(RuntimeEnvironment.getApplication(), settings);
        for (final Object[] s : SWITCHES)
        {
            assertEquals((String) s[0], !((Boolean) s[2]), get((String) s[1]));
        }
        for (final Object[] n : NUMBERS)
        {
            assertEquals((String) n[0], n[4], get((String) n[1]));
        }
        assertEquals(0, get("PREF__attachment_download_mode"));
        assertEquals(0, get("PREF__udp_enabled"));
        assertEquals("NV21", get("PREF__camera_get_preview_format"));
        assertEquals(NotifyLevel.OFF, get("PREF__notification_level"));
        assertEquals(false, get("PREF__notification_vibrate"));
        assertEquals(false, get("PREF__use_push_service"));
        assertEquals("Low", TRIFAGlobals.LOWER_GLOBAL_AUDIO_BITRATE, TRIFAGlobals.GLOBAL_AUDIO_BITRATE);
        assertTrue(KhandaqEmojiShown.hidesLivingBeings());
        assertFalse(ChatWordsLook.coloredNamesInGroups());
    }

    @Test
    public void a_value_that_cannot_be_read_falls_back_as_it_did() throws Exception
    {
        final SharedPreferences.Editor broken = settings.edit();
        for (final String key : new String[]{"X_battery_saving_timeout", "video_call_quality", "higher_audio_quality",
                                             "min_audio_samplingrate_out", "X_audio_recording_frame_size",
                                             "video_cam_resolution", "X_eac_delay_ms_2",
                                             "message_paging_num_msgs_per_page", "X_audio_play_buffer_custom"})
        {
            broken.putString(key, "x");
        }
        // Text where a number or a switch is kept: these were read in a try, the others never were.
        for (final String key : new String[]{"attachment_download_mode", "allow_screen_off_in_audio_call",
                                             "X_zoom_incoming_video", "compact_friendlist",
                                             "allow_file_sharing_to_trifa_via_intent",
                                             "allow_open_encrypted_file_via_intent", "gainprocessing_active",
                                             "rnnoise_active", "aec_active", PushServicePreference.TURNED_ON_KEY,
                                             "mic_gain_factor"})
        {
            broken.putString(key, "x");
        }
        broken.commit();
        sentinels();
        AppSettings.load(RuntimeEnvironment.getApplication(), settings);
        AppSettings.loadOnResume(settings);
        assertEquals(15, get("PREF__X_battery_saving_timeout"));
        assertEquals(2, get("PREF__video_call_quality"));
        assertEquals(2, get("PREF__higher_audio_quality"));
        assertEquals(TRIFAGlobals.HIGHER_GLOBAL_AUDIO_BITRATE, TRIFAGlobals.GLOBAL_AUDIO_BITRATE);
        assertEquals(MainActivity.SAMPLE_RATE_FIXED, get("PREF__min_audio_samplingrate_out"));
        assertEquals(MainActivity.FRAME_SIZE_FIXED, get("PREF__X_audio_recording_frame_size"));
        assertEquals(0, get("PREF__video_cam_resolution"));
        assertEquals(2, get("PREF__attachment_download_mode"));
        assertEquals(true, get("PREF__allow_screen_off_in_audio_call"));
        assertEquals(false, get("PREF__X_zoom_incoming_video"));
        assertEquals(false, get("PREF__compact_friendlist"));
        assertEquals(true, get("PREF__allow_file_sharing_to_trifa_via_intent"));
        assertEquals(false, get("PREF__allow_open_encrypted_file_via_intent"));
        assertEquals(true, get("PREF__gainprocessing_active"));
        assertEquals(true, get("PREF__rnnoise_active"));
        assertEquals(true, get("PREF__use_software_aec"));
        assertEquals(PushServicePreference.DEFAULT, get("PREF__use_push_service"));
        assertEquals(80, get("PREF__X_eac_delay_ms"));
        assertEquals(0, get("PREF__message_paging_num_msgs_per_page"));
        assertEquals(false, get("PREF__messageview_paging"));
        assertEquals(0, get("PREF__X_audio_play_buffer_custom"));
        assertEquals(1.0f, get("PREF_mic_gain_factor"));
    }

    @Test
    public void the_limits_and_the_fixed_values_hold() throws Exception
    {
        settings.edit()
                .putString("video_cam_resolution", "2")
                .putString("higher_audio_quality", "1")
                .putString("min_audio_samplingrate_out", "Auto")
                .putString("X_audio_recording_frame_size", "40")
                .putString("message_paging_num_msgs_per_page", "10")
                .putInt("mic_gain_factor", 0)
                .commit();
        AppSettings.load(RuntimeEnvironment.getApplication(), settings);
        AppSettings.loadOnResume(settings);
        assertEquals("Full HD went, a saved one is HD", 1, get("PREF__video_cam_resolution"));
        assertEquals("1", settings.getString("video_cam_resolution", null));
        assertEquals(TRIFAGlobals.NORMAL_GLOBAL_AUDIO_BITRATE, TRIFAGlobals.GLOBAL_AUDIO_BITRATE);
        assertEquals(MainActivity.SAMPLE_RATE_FIXED, get("PREF__min_audio_samplingrate_out"));
        assertEquals(MainActivity.FRAME_SIZE_FIXED, get("PREF__X_audio_recording_frame_size"));
        assertEquals("paging is read, then turned off", 0, get("PREF__message_paging_num_msgs_per_page"));
        assertEquals(false, get("PREF__messageview_paging"));
        assertEquals(1.0f, get("PREF_mic_gain_factor"));

        settings.edit().putString("min_audio_samplingrate_out", "16000").putInt("mic_gain_factor", 99).commit();
        AppSettings.load(RuntimeEnvironment.getApplication(), settings);
        AppSettings.loadOnResume(settings);
        assertEquals(MainActivity.SAMPLE_RATE_FIXED, get("PREF__min_audio_samplingrate_out"));
        assertEquals(30.0f, get("PREF_mic_gain_factor"));

        settings.edit().putInt("mic_gain_factor", 7).commit();
        AppSettings.loadOnResume(settings);
        assertEquals(7.0f, get("PREF_mic_gain_factor"));
    }

    @Test
    public void what_is_put_right_once_is_put_right_before_it_is_read() throws Exception
    {
        settings.edit()
                .putBoolean(NetworkDefaults.UDP, false)
                .putBoolean(NetworkDefaults.LAN, false)
                .putBoolean(AutoDownloadPreference.APPLIED_KEY, true)
                .putBoolean(AutoDownloadPreference.KEY_ALL_FILES, false)
                .putBoolean(PushUrlValidator.OLD_THIRD_PARTY_SWITCHES[0], true)
                .putBoolean(PushServicePreference.KEY, false)
                .putBoolean(KhandaqVibration.OLD_KEY, false)
                .commit();
        AppSettings.load(RuntimeEnvironment.getApplication(), settings);
        assertEquals("UDP and the local network are put on once", 1, get("PREF__udp_enabled"));
        assertEquals(true, get("PREF__local_discovery_enabled"));
        assertEquals("the older switches go into the choice first", 0, get("PREF__attachment_download_mode"));
        assertFalse(settings.contains(PushUrlValidator.OLD_THIRD_PARTY_SWITCHES[0]));
        assertEquals("push is turned on once", true, get("PREF__use_push_service"));
        assertEquals("the vibration is made from the old switch", false, get("PREF__notification_vibrate"));
        assertEquals(KhandaqVibration.NEVER, settings.getString(KhandaqVibration.KEY, null));

        // Once only: what the person turns after it stays.
        settings.edit()
                .putBoolean(NetworkDefaults.UDP, false)
                .putBoolean(NetworkDefaults.LAN, false)
                .putBoolean(PushServicePreference.KEY, false)
                .commit();
        AppSettings.load(RuntimeEnvironment.getApplication(), settings);
        assertEquals(0, get("PREF__udp_enabled"));
        assertEquals(false, get("PREF__local_discovery_enabled"));
        assertEquals(false, get("PREF__use_push_service"));
    }

    @Test
    public void only_onResume_reads_the_rest() throws Exception
    {
        sentinels();
        AppSettings.loadOnResume(settings);
        for (final Object[] r : ON_RESUME)
        {
            assertEquals((String) r[0], r[1], get((String) r[0]));
        }
        for (final Object[] s : SWITCHES)
        {
            assertEquals("loadOnResume leaves " + s[1], sentinel(s[2]), get((String) s[1]));
        }

        settings.edit()
                .putBoolean("X_tox_set_do_not_sync_av", true)
                .putString("X_eac_delay_ms_2", "120")
                .putString("X_audio_play_buffer_custom", "3")
                .commit();
        AppSettings.loadOnResume(settings);
        assertEquals(true, get("PREF__tox_set_do_not_sync_av"));
        assertEquals(120, get("PREF__X_eac_delay_ms"));
        assertEquals(3, get("PREF__X_audio_play_buffer_custom"));
    }

    @Test
    public void the_main_screen_and_the_application_read_them_only_here()
    {
        final String main = java("MainActivity.java");
        final String create = body(main, "private void onCreateContinue(final Bundle savedInstanceState)");
        final String resume = body(main, "protected void onResume()");
        assertEquals(2, count(main, "AppSettings.load(this, settings);"));
        assertEquals(1, count(create, "AppSettings.load(this, settings);"));
        assertFalse("only the return reads the rest", create.contains("AppSettings.loadOnResume("));
        assertTrue(create.indexOf("AppSettings.load(this, settings);") < create.indexOf("SocksProxy.load(settings);"));
        assertTrue(resume.contains("SharedPreferences settings = PreferenceManager.getDefaultSharedPreferences(this); "
                                   + "AppSettings.load(this, settings); AppSettings.loadOnResume(settings);"));
        // The audio of a call is told the two switches each time the main screen comes back, after they are read.
        final int read = resume.indexOf("AppSettings.loadOnResume(settings);");
        assertTrue(resume.indexOf("if (PREF__gainprocessing_active) { set_gainprocessing_active(1); } "
                                  + "else { set_gainprocessing_active(0); }") > read);
        assertTrue(resume.indexOf("if (PREF__rnnoise_active) { set_rnnoise_active(1); } "
                                  + "else { set_rnnoise_active(0); }") > read);
        final List<String> keys = new ArrayList<>();
        for (final Object[] s : SWITCHES)
        {
            keys.add((String) s[0]);
        }
        for (final Object[] n : NUMBERS)
        {
            keys.add((String) n[0]);
        }
        for (final String key : new String[]{"min_audio_samplingrate_out", "attachment_download_mode",
                                             "X_audio_recording_frame_size", "camera_get_preview_format",
                                             "X_tox_set_do_not_sync_av", "X_eac_delay_ms_2",
                                             "message_paging_num_msgs_per_page", "X_audio_play_buffer_custom",
                                             "mic_gain_factor"})
        {
            keys.add(key);
        }
        final String app = java("MainApplication.java");
        final String reads = java("AppSettings.java");
        for (final String key : keys)
        {
            final String word = NetworkDefaults.LAN.equals(key) ? "NetworkDefaults.LAN"
                                : NetworkDefaults.IPV6.equals(key) ? "NetworkDefaults.IPV6" : "\"" + key + "\"";
            assertFalse("MainActivity reads " + key, main.contains(word));
            assertFalse("MainApplication reads " + key, app.contains(word));
            assertTrue("AppSettings reads " + key, reads.contains(word));
        }
        for (final String loader : new String[]{"KhandaqVibration.load(settings)", "NotificationPreference.level(",
                                                "ChatWordsLook.read(", "NetworkDefaults.takeSwitchesOnce(",
                                                "AutoDownloadPreference.mergeOlderSwitchesOnce(",
                                                "PushUrlValidator.forgetOldThirdPartySwitches(",
                                                "PushServicePreference.load(", "applyGlobalVideoBitrateFromPrefs(",
                                                "KhandaqEmojiShown.setHidesLivingBeings("})
        {
            assertFalse("MainActivity calls " + loader, main.contains(loader));
        }
        // The application and onCreate read Hide emoji of living beings there too, each before it installs the emoji.
        final String hide = "AppSettings.loadHideLivingBeings(PreferenceManager.getDefaultSharedPreferences(this));";
        assertTrue(body(main, "protected void onCreate(Bundle savedInstanceState)").contains(
                hide + " EmojiManager.install(new KhandaqGoogleEmojiProvider());"));
        assertTrue(app.indexOf(hide) > 0
                   && app.indexOf(hide) < app.indexOf("EmojiManager.install(new KhandaqGoogleEmojiProvider());"));
        assertFalse(app.contains("KhandaqEmojiShown.setHidesLivingBeings("));
        assertEquals(1, count(reads, "KhandaqEmojiShown.setHidesLivingBeings("));
    }

    /** Every static AppSettings writes, set to what no read gives, so that a read that is missing shows. */
    private static void sentinels() throws Exception
    {
        for (final Object[] s : SWITCHES)
        {
            set((String) s[1], sentinel(s[2]));
        }
        for (final Object[] n : NUMBERS)
        {
            set((String) n[1], sentinel(n[2]));
        }
        for (final Object[] o : OTHERS)
        {
            set((String) o[0], sentinel(o[1]));
        }
        set("PREF__X_audio_recording_frame_size", -7);
        set("PREF__global_font_size", -7);
        for (final Object[] r : ON_RESUME)
        {
            set((String) r[0], sentinel(r[1]));
        }
        TRIFAGlobals.GLOBAL_AUDIO_BITRATE = -7;
        TRIFAGlobals.GLOBAL_VIDEO_BITRATE = -7;
    }

    private static Object sentinel(final Object value)
    {
        if (value instanceof Boolean)
        {
            return !((Boolean) value);
        }
        if (value instanceof Float)
        {
            return -7.0f;
        }
        if (value instanceof String)
        {
            return "sentinel";
        }
        return -7;
    }

    private static Object get(final String name) throws Exception
    {
        final Field f = MainActivity.class.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(null);
    }

    private static void set(final String name, final Object value) throws Exception
    {
        final Field f = MainActivity.class.getDeclaredField(name);
        f.setAccessible(true);
        f.set(null, value);
    }

    private static int count(final String text, final String part)
    {
        int found = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + part.length()))
        {
            found++;
        }
        return found;
    }
}
