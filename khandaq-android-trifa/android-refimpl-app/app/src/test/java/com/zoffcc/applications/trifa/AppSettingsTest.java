package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.BuildConfig;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.io.ByteArrayInputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilderFactory;

import static com.zoffcc.applications.trifa.SettingsParitySource.RES;
import static com.zoffcc.applications.trifa.SettingsParitySource.body;
import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static com.zoffcc.applications.trifa.SettingsParitySource.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (docs/DESIGN-start-without-screen.md, commit 2 and section 11): every setting the main screen read in its two
 * blocks, onCreateContinue and onResume, read in AppSettings now: under its key, with the default it had there, and
 * with the fallback, the limit or the fixed value it had. The two blocks agreed on every key both read.
 * KHANDAQ (docs/PARITY-settings.md, Differences that stay; 26.12.2026): those tests read as a debug build, which shows
 * and reads the rows of Settings' developer groups; a release, which shows none of them and takes each at its
 * default, has tests of its own here.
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
            {"video_cam_resolution", "PREF__video_cam_resolution", 1, "2", 2},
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

    /**
     * Every row of Settings' developer groups (the categories cat_dev_* of pref_general.xml), with the static of
     * MainActivity it is read into. A row added to those groups fails these tests until it is here and AppSettings
     * reads it as a developer row.
     */
    private static final String[][] DEVELOPER_ROWS = {
            {"U_keep_nospam", "PREF__U_keep_nospam"},
            {"X_eac_delay_ms_2", "PREF__X_eac_delay_ms"},
            {"X_audio_play_buffer_custom", "PREF__X_audio_play_buffer_custom"},
            {"X_audio_recording_frame_size", "PREF__X_audio_recording_frame_size"},
            {"X_battery_saving_mode", "PREF__X_battery_saving_mode"},
            {"X_battery_saving_timeout", "PREF__X_battery_saving_timeout"},
            {"X_misc_button_enabled", "PREF__X_misc_button_enabled"},
            {"X_tox_set_do_not_sync_av", "PREF__tox_set_do_not_sync_av"},
            {"X_zoom_incoming_video", "PREF__X_zoom_incoming_video"},
    };
    /** The developer row that is read and then set to its fixed value, in every build. */
    private static final String FIXED_ROW = "X_audio_recording_frame_size";

    /** The values of the statics AppSettings writes, put back after each test: other tests of this JVM read them. */
    private final List<Object[]> kept = new ArrayList<>();
    private SharedPreferences settings;
    /** Whether the build itself shows and reads the developer rows, before setUp makes each test a debug build. */
    private boolean shownByTheBuild;

    @Before
    public void setUp() throws Exception
    {
        final Class<?>[] owners = {MainActivity.class, TRIFAGlobals.class, Callstate.class, KhandaqVibration.class,
                                   ChatWordsLook.class, KhandaqEmojiShown.class, AppSettings.class};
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
        shownByTheBuild = AppSettings.developerRowsShown;
        AppSettings.developerRowsShown = true;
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
        assertEquals(1, get("PREF__video_cam_resolution"));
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
                .putString("video_cam_resolution", "0")
                .putString("higher_audio_quality", "1")
                .putString("min_audio_samplingrate_out", "Auto")
                .putString("X_audio_recording_frame_size", "40")
                .putString("message_paging_num_msgs_per_page", "10")
                .putInt("mic_gain_factor", 0)
                .commit();
        AppSettings.load(RuntimeEnvironment.getApplication(), settings);
        AppSettings.loadOnResume(settings);
        assertEquals("Standard went (task 55), a kept one is HD", 1, get("PREF__video_cam_resolution"));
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

    /**
     * KHANDAQ (docs/PARITY-settings.md, A-163 and A-165; 26.12.2026): nothing is taken from what the old notification
     * screen kept (OldNotificationScreenTest): the statics read with its two values turned are those read without them.
     */
    @Test
    public void nothing_is_taken_from_what_the_old_notification_screen_kept() throws Exception
    {
        // The first start puts right what is put right once.
        AppSettings.load(RuntimeEnvironment.getApplication(), settings);
        sentinels();
        AppSettings.load(RuntimeEnvironment.getApplication(), settings);
        AppSettings.loadOnResume(settings);
        final Map<String, Object> without = statics();

        settings.edit()
                .putBoolean(OldNotificationScreenTest.RECEIPTS, false)
                .putInt(OldNotificationScreenTest.VOLUME, 10)
                .commit();
        sentinels();
        AppSettings.load(RuntimeEnvironment.getApplication(), settings);
        AppSettings.loadOnResume(settings);
        assertEquals(without, statics());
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

    @Test
    public void a_release_takes_every_row_of_the_developer_groups_at_its_default() throws Exception
    {
        // Set in a debug build, or in a release up to 0.2.10, which showed them: a release cannot set them back.
        final Map<String, Object> keptValues = keepEveryDeveloperRowOffItsDefault();
        AppSettings.developerRowsShown = false;
        sentinels();
        AppSettings.load(RuntimeEnvironment.getApplication(), settings);
        AppSettings.loadOnResume(settings);
        final List<String> notAtDefault = new ArrayList<>();
        final List<String> notKept = new ArrayList<>();
        for (final Element row : developerRows())
        {
            final String key = row.getAttribute("android:key");
            final Object expected = FIXED_ROW.equals(key) ? MainActivity.FRAME_SIZE_FIXED
                                                          : asRead(row, row.getAttribute("android:defaultValue"));
            if (!expected.equals(get(staticOf(key))))
            {
                notAtDefault.add(key + "=" + get(staticOf(key)));
            }
            if (!keptValues.get(key).equals(settings.getAll().get(key)))
            {
                notKept.add(key);
            }
        }
        assertEquals("a release read these rows as kept", "[]", notAtDefault.toString());
        assertEquals("these kept values went", "[]", notKept.toString());
    }

    @Test
    public void a_debug_build_reads_every_row_of_the_developer_groups_as_kept() throws Exception
    {
        final Map<String, Object> keptValues = keepEveryDeveloperRowOffItsDefault();
        AppSettings.developerRowsShown = true;
        sentinels();
        AppSettings.load(RuntimeEnvironment.getApplication(), settings);
        AppSettings.loadOnResume(settings);
        final List<String> notAsKept = new ArrayList<>();
        for (final Element row : developerRows())
        {
            final String key = row.getAttribute("android:key");
            final Object expected = FIXED_ROW.equals(key) ? MainActivity.FRAME_SIZE_FIXED
                                                          : asRead(row, String.valueOf(keptValues.get(key)));
            if (!expected.equals(get(staticOf(key))))
            {
                notAsKept.add(key + "=" + get(staticOf(key)));
            }
        }
        assertEquals("a debug build did not read these rows as kept", "[]", notAsKept.toString());
    }

    @Test
    public void one_flag_of_the_build_hides_the_developer_groups_and_reads_their_rows() throws Exception
    {
        assertEquals("debug builds show and read them, a release neither", BuildConfig.DEBUG, shownByTheBuild);
        final Map<String, List<Element>> groups = developerGroups();
        assertEquals(new TreeSet<>(Arrays.asList(AppSettings.DEVELOPER_CATEGORIES)), new TreeSet<>(groups.keySet()));
        final Set<String> rows = new TreeSet<>();
        for (final Element row : developerRows())
        {
            rows.add(row.getAttribute("android:key"));
        }
        final Set<String> known = new TreeSet<>();
        for (final String[] row : DEVELOPER_ROWS)
        {
            known.add(row[0]);
        }
        assertEquals("the rows of the developer groups", known, rows);

        // AppSettings reads each of them as a developer row only, and nothing else as one.
        final String reads = java("AppSettings.java");
        final List<String> notOnlyAsDeveloperRows = new ArrayList<>();
        for (final String key : rows)
        {
            final int all = count(reads, "\"" + key + "\"");
            if (all == 0 || all != count(reads, "developerRow(settings, \"" + key + "\","))
            {
                notOnlyAsDeveloperRows.add(key);
            }
        }
        assertEquals("AppSettings reads these otherwise or not at all", "[]", notOnlyAsDeveloperRows.toString());
        final Matcher call = Pattern.compile("developerRow\\(settings, \"([^\"]+)\",").matcher(reads);
        while (call.find())
        {
            assertTrue(call.group(1) + " is not a row of the developer groups", rows.contains(call.group(1)));
        }

        // Settings takes out of a release the groups that a release does not read, by the same flag.
        final String screen = java("SettingsActivity.java");
        assertTrue(screen.contains("if (!AppSettings.developerRowsShown) {"));
        assertTrue(screen.contains("for (final String catKey : AppSettings.DEVELOPER_CATEGORIES)"));
        assertFalse(screen.contains("BuildConfig.DEBUG"));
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

    /** The statics setUp keeps that hold a number, a switch, a text, a letter or an enum, by owner and name. */
    private Map<String, Object> statics() throws Exception
    {
        final Map<String, Object> values = new TreeMap<>();
        for (final Object[] k : kept)
        {
            final Field f = (Field) k[0];
            final Object value = f.get(null);
            if ((value == null) || (value instanceof Number) || (value instanceof Boolean) || (value instanceof String)
                || (value instanceof Character) || value.getClass().isEnum())
            {
                values.put(f.getDeclaringClass().getSimpleName() + "." + f.getName(), value);
            }
        }
        return values;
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

    /** The developer groups of pref_general.xml, its categories cat_dev_*, each with the rows under it. */
    private static Map<String, List<Element>> developerGroups() throws Exception
    {
        final Document doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(
                new ByteArrayInputStream(read(RES + "xml/pref_general.xml").getBytes(StandardCharsets.UTF_8)));
        final Map<String, List<Element>> groups = new LinkedHashMap<>();
        final NodeList categories = doc.getElementsByTagName("PreferenceCategory");
        for (int i = 0; i < categories.getLength(); i++)
        {
            final Element category = (Element) categories.item(i);
            if (!category.getAttribute("android:key").startsWith("cat_dev_"))
            {
                continue;
            }
            final List<Element> rows = new ArrayList<>();
            for (Node n = category.getFirstChild(); n != null; n = n.getNextSibling())
            {
                if (n instanceof Element)
                {
                    rows.add((Element) n);
                }
            }
            groups.put(category.getAttribute("android:key"), rows);
        }
        assertFalse("pref_general.xml has developer groups", groups.isEmpty());
        return groups;
    }

    private static List<Element> developerRows() throws Exception
    {
        final List<Element> rows = new ArrayList<>();
        for (final List<Element> group : developerGroups().values())
        {
            rows.addAll(group);
        }
        return rows;
    }

    /** Keeps every developer row at a value other than its default: a switch turned, a number 7 more. */
    private Map<String, Object> keepEveryDeveloperRowOffItsDefault() throws Exception
    {
        final Map<String, Object> keptValues = new LinkedHashMap<>();
        final SharedPreferences.Editor editor = settings.edit();
        for (final Element row : developerRows())
        {
            final String key = row.getAttribute("android:key");
            final String byDefault = row.getAttribute("android:defaultValue");
            if (isSwitch(row))
            {
                final boolean turned = !Boolean.parseBoolean(byDefault);
                editor.putBoolean(key, turned);
                keptValues.put(key, turned);
            }
            else
            {
                final String other = String.valueOf(Integer.parseInt(byDefault) + 7);
                editor.putString(key, other);
                keptValues.put(key, other);
            }
        }
        editor.commit();
        return keptValues;
    }

    /** The value of the static a row's text gives: a switch's boolean, the number of the others. */
    private static Object asRead(final Element row, final String text)
    {
        return isSwitch(row) ? (Object) Boolean.parseBoolean(text) : (Object) Integer.parseInt(text);
    }

    private static boolean isSwitch(final Element row)
    {
        return "SwitchPreference".equals(row.getTagName()) || "CheckBoxPreference".equals(row.getTagName());
    }

    private static String staticOf(final String key)
    {
        for (final String[] row : DEVELOPER_ROWS)
        {
            if (row[0].equals(key))
            {
                return row[1];
            }
        }
        throw new AssertionError(key + " is a row of the developer groups that DEVELOPER_ROWS does not list");
    }
}
