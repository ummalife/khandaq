package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.SettingsParitySource.LANGUAGES;
import static com.zoffcc.applications.trifa.SettingsParitySource.RES;
import static com.zoffcc.applications.trifa.SettingsParitySource.body;
import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static com.zoffcc.applications.trifa.SettingsParitySource.read;
import static com.zoffcc.applications.trifa.SettingsParitySource.string;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (calls, CALL-05, docs/DESIGN-call-quality.md): Settings > Calls on Android has the rows every client has,
 * and a call does what they say. The call screen needs a running call and the processing is native, so the wiring is
 * read from the sources, as CallMediaTest does.
 */
public class CallSettingsTest
{
    /** The default of the preference {@code key} in pref_general.xml. */
    private static String defaultOf(final String prefs, final String key)
    {
        final int at = prefs.indexOf("android:key=\"" + key + "\"");
        assertTrue(key + " not in pref_general.xml", at >= 0);
        final String element = prefs.substring(prefs.lastIndexOf('<', at), prefs.indexOf('>', at));
        final Matcher value = Pattern.compile("android:defaultValue=\"([^\"]*)\"").matcher(element);
        assertTrue(key + " has no default", value.find());
        return value.group(1);
    }

    /**
     * KHANDAQ (docs/DESIGN-start-without-screen.md, commit 2): the code that reads the settings, AppSettings, which the
     * main screen runs as it starts and again each time it comes back from Settings.
     */
    private static String settingsRead()
    {
        assertEquals(2, count(java("MainActivity.java"), "AppSettings.load(this, settings);"));
        return java("AppSettings.java");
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

    @Test
    public void aCallFollowsTheEchoNoiseAndLevelRows()
    {
        // They were forced on when a call started, so the rows changed nothing in a call.
        final String processing = body(java("CallingActivity.java"),
                                       "static void applyCallAudioProcessing(boolean speaker)");
        assertTrue(processing.contains("set_aec_active(PREF__use_software_aec ? 1 : 0);"));
        assertTrue(processing.contains("set_rnnoise_active(PREF__rnnoise_active ? 1 : 0);"));
        assertTrue(processing.contains("set_gainprocessing_active(PREF__gainprocessing_active ? 1 : 0);"));
        assertFalse(processing.contains("set_aec_active(1);"));
        assertFalse(processing.contains("set_rnnoise_active(1);"));
        assertFalse(processing.contains("set_gainprocessing_active(1);"));
    }

    @Test
    public void echoNoiseAndLevelAreRowsAndOnByDefault()
    {
        final String prefs = read(RES + "xml/pref_general.xml");
        assertEquals("true", defaultOf(prefs, "aec_active"));
        assertEquals("true", defaultOf(prefs, "rnnoise_active"));
        assertEquals("true", defaultOf(prefs, "gainprocessing_active"));
        final String main = java("MainActivity.java");
        // Read when the app starts and again when it comes back from Settings.
        final String reads = settingsRead();
        assertEquals(1, count(reads, "PREF__use_software_aec = settings.getBoolean(\"aec_active\", true);"));
        assertEquals(1, count(reads, "PREF__rnnoise_active = settings.getBoolean(\"rnnoise_active\", true);"));
        assertTrue(main.contains("static boolean PREF__rnnoise_active = true;"));
        assertTrue(main.contains("static boolean PREF__use_software_aec = true;"));
        for (final String language : LANGUAGES)
        {
            assertNotNull(language, string(language, "air_pref_echo_title"));
            assertNotNull(language, string(language, "air_pref_echo_summary"));
        }
    }

    /** AU1: the recorder sends 20 ms frames (960 samples at 48 kHz mono), as iOS and the desktop. */
    @Test
    public void theMicrophoneGoesOutIn20MsFrames()
    {
        final String main = java("MainActivity.java");
        assertTrue(main.contains("static int FRAME_SIZE_FIXED = 20;"));
        // Its start value; the saved value of the old debug row is overridden right after it is read, both times
        // it is read, and its fallback is the same.
        assertEquals(1, count(main, "PREF__X_audio_recording_frame_size = FRAME_SIZE_FIXED;"));
        final String reads = settingsRead();
        assertEquals(2, count(reads, "PREF__X_audio_recording_frame_size = FRAME_SIZE_FIXED;"));
        assertFalse(main.contains("PREF__X_audio_recording_frame_size = 40;"));
        assertFalse(reads.contains("PREF__X_audio_recording_frame_size = 40;"));
        // The recorder's buffer, and so each frame sent, is that many milliseconds of 16-bit samples.
        assertTrue(java("AudioRecording.java").contains(
                "NativeAudio.n_rec_buf_size_in_bytes = ((sampling_rate * channel_count * 2) / 1000) * "
                + "PREF__X_audio_recording_frame_size;"));
    }

    /** AU5 and F1: High 64, Medium 32, Low 16 kbit/s, High by default, as on iOS and the desktop. */
    @Test
    public void audioQualityIsHigh64Medium32Low16()
    {
        assertEquals(64, TRIFAGlobals.HIGHER_GLOBAL_AUDIO_BITRATE);
        assertEquals(32, TRIFAGlobals.NORMAL_GLOBAL_AUDIO_BITRATE);
        assertEquals(16, TRIFAGlobals.LOWER_GLOBAL_AUDIO_BITRATE);
        assertEquals("2", defaultOf(read(RES + "xml/pref_general.xml"), "higher_audio_quality"));
        final String reads = settingsRead();
        assertEquals(1, count(reads, "PREF__higher_audio_quality = "
                                     + "Integer.parseInt(settings.getString(\"higher_audio_quality\", \"2\"));"));
        final String entries = read(RES + "values/strings_air_settings.xml");
        final int list = entries.indexOf("name=\"air_pref_call_quality_entries\"");
        assertTrue(entries.substring(list, entries.indexOf("</string-array>", list))
                          .replaceAll("\\s+", "").contains("<item>High</item><item>Medium</item><item>Low</item>"));
    }

    /** VI1 and F3: the video starts at 600 kbit/s and the encoder climbs to 1200 at most, as on iOS and the desktop. */
    @Test
    public void videoStartsAt600AndTopsOutAt1200()
    {
        assertEquals(600, TRIFAGlobals.VIDEO_CALL_START_BITRATE);
        assertEquals(1200, TRIFAGlobals.VIDEO_CALL_MAX_BITRATE);
        // A mobile link keeps its lower ceilings.
        assertTrue(TRIFAGlobals.VIDEO_BITRATE_CELLULAR_CEILING <= TRIFAGlobals.VIDEO_CALL_MAX_BITRATE);
        final String helper = java("HelperGeneric.java");
        assertTrue(body(helper, "public static int videoStartBitrate(Context ctx)")
                           .contains("applyNetworkVideoBitrateCap(ctx, VIDEO_CALL_START_BITRATE)"));
        assertTrue(body(helper, "public static int videoMaxBitrate(Context ctx)")
                           .contains("applyNetworkVideoBitrateCap(ctx, VIDEO_CALL_MAX_BITRATE)"));
        assertTrue(body(helper, "public static void applyGlobalVideoBitrateFromPrefs(Context ctx)")
                           .contains("GLOBAL_VIDEO_BITRATE = videoStartBitrate(ctx);"));
        assertTrue(body(helper, "public static void adaptVideoBitrateFromSuggestion(long suggestedVideoBitrate)")
                           .contains("int qualityMax = videoMaxBitrate(context_s);"));
        final String bounds = body(java("CallingActivity.java"), "public static void set_min_and_max_video_bitrate()");
        assertTrue(bounds.contains("int value1 = VIDEO_CALL_MAX_BITRATE;"));
        assertFalse(bounds.contains("value1 * 2"));
        assertFalse(bounds.contains("value1 * 1.5"));
        assertTrue(bounds.contains("applyNetworkVideoBitrateCap(context_s, value1)"));
    }

    /** VI2 and F4: Standard is 640x480 and the default, HD 1280x720; Full HD went, a saved one reads as HD. */
    @Test
    public void theCameraIsStandard640x480OrHd1280x720()
    {
        assertTrue(java("CameraWrapper.java").contains(
                "int IMAGE_WIDTH = 640; int IMAGE_HEIGHT = 480; if (PREF__video_cam_resolution >= 1) "
                + "{ IMAGE_WIDTH = 1280; IMAGE_HEIGHT = 720; }"));
        assertEquals("0", defaultOf(read(RES + "xml/pref_general.xml"), "video_cam_resolution"));
        final String reads = settingsRead();
        assertEquals(1, count(reads, "PREF__video_cam_resolution = "
                                     + "Integer.parseInt(settings.getString(\"video_cam_resolution\", \"\" + 0));"));
        assertEquals(1, count(reads, "settings.edit().putString(\"video_cam_resolution\", \"1\").apply();"));
        for (final String language : LANGUAGES)
        {
            assertEquals(language, 2, items(read(RES + language + "/strings_air_settings.xml"),
                                             "air_pref_resolution_entries"));
        }
        // The stored values are English only (StoredValuesTest).
        assertEquals(2, items(read(RES + "values/strings.xml"), "pref_video_cam_resolution_values"));
    }

    private static int items(final String resources, final String array)
    {
        final int at = resources.indexOf("<string-array name=\"" + array + "\"");
        assertTrue(array, at >= 0);
        return count(resources.substring(at, resources.indexOf("</string-array>", at)), "<item>");
    }

    @Test
    public void theCallRowsStandInTheOrderOfEveryClientWithoutTheDeadBoost()
    {
        final String settings = java("SettingsActivity.java");
        final String sections = body(settings, "private static final String[][] SECTION_KEYS =");
        final int quality = sections.indexOf("\"higher_audio_quality\"");
        final int echo = sections.indexOf("\"aec_active\"");
        final int noise = sections.indexOf("\"rnnoise_active\"");
        final int level = sections.indexOf("\"gainprocessing_active\"");
        assertTrue(quality >= 0 && quality < echo && echo < noise && noise < level);
        // F2: the boost reaches only wanted_mic_gain* in native-audio-jni.c, which nothing reads: no rows.
        final String hidden = settings.substring(settings.indexOf("private static final String[] NOT_DRAWN_KEYS"));
        final String notDrawn = hidden.substring(0, hidden.indexOf("};"));
        assertTrue(notDrawn.contains("\"mic_gain_factor\""));
        assertTrue(notDrawn.contains("\"mic_gain_factor_toggle\""));
    }

    /**
     * KHANDAQ (redesign v2, C11 Calls; DIFFS.md X4, main's decisions 17.12.2026): Audio quality is chosen in place, the
     * kit's check rows under its name with its line as the footnote, and Camera resolution is the kit's segment of
     * Standard and HD under its name; each writes what the choice of its dialog wrote. Echo and noise stay two
     * switches with their lines; the headings Call sound and Call video give way to the names of the lists, as on iOS.
     */
    @Test
    public void theListsOfCallsStandInPlaceUnderTheirNames()
    {
        assertEquals(SettingsActivity.GeneralPreferenceFragment.InPlace.CHECKS,
                     SettingsActivity.GeneralPreferenceFragment.inPlace("higher_audio_quality"));
        assertEquals(SettingsActivity.GeneralPreferenceFragment.InPlace.SEGMENT,
                     SettingsActivity.GeneralPreferenceFragment.inPlace("video_cam_resolution"));
        for (final String key : new String[]{"aec_active", "rnnoise_active", "gainprocessing_active",
                                             "camera_get_preview_format", "own_proxy_type", "set_fps"})
        {
            assertEquals(key, null, SettingsActivity.GeneralPreferenceFragment.inPlace(key));
        }
        final String settings = java("SettingsActivity.java");
        final String build = body(settings, "private void buildAirRows()");
        assertTrue(build.contains("if (preference instanceof ListPreference && inPlace(key) != null) { "
                                  + "addPlate(column, title, rows); rows.clear(); title = null; "
                                  + "addInPlace(column, (ListPreference) preference, inPlace(key)); }"));
        final String place = body(settings, "private void addInPlace(final LinearLayout column,");
        assertTrue(place.contains("rows[i] = new AirSettingRow(context, entries[i], false).asChoice();"));
        assertTrue(place.contains("rows[i].setChosen(i == chosen);"));
        assertTrue(place.contains("AirScreenKit.segment( context, preference.getTitle(), Arrays.copyOf(entries, count),"));
        assertTrue(place.contains("AirScreenKit.showSegment(segment, preference.findIndexOfValue(preference.getValue()));"));
        assertTrue(place.contains("AirScreenKit.addSection(column, preference.getTitle(), preference.getSummary(), "
                                  + "choices);"));
        // The same writes and guards as the dialog's choice (pick).
        assertTrue(body(settings, "private void choose(final ListPreference preference, final String value)").contains(
                "if (takesTaps(preference) && !value.equals(preference.getValue()) && accepts(preference, value)) "
                + "{ preference.setValue(value); } refreshAirRows();"));
        // Two entries make the segment: Standard and HD.
        assertEquals(2, items(read(RES + "values/strings_air_settings.xml"), "air_pref_resolution_entries"));
    }
}
