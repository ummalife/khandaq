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

    /**
     * VI1, F3 and task 55 (docs/DESIGN-call-quality.md section 8): the video starts at 600 kbit/s and the encoder
     * climbs to the ceiling of Camera quality, 2000 for HD and 4000 for Full HD; a mobile link keeps its lower
     * ceilings.
     */
    @Test
    public void videoStartsAt600AndClimbsToTheCeilingOfCameraQuality()
    {
        assertEquals(600, TRIFAGlobals.VIDEO_CALL_START_BITRATE);
        assertTrue(TRIFAGlobals.VIDEO_BITRATE_CELLULAR_CEILING < CameraQuality.HD_KBPS);
        final String helper = java("HelperGeneric.java");
        assertTrue(body(helper, "public static int videoStartBitrate(Context ctx)")
                           .contains("applyNetworkVideoBitrateCap(ctx, VIDEO_CALL_START_BITRATE)"));
        final String max = body(helper, "public static int videoMaxBitrate(Context ctx)");
        assertTrue(max.contains("final int ceiling = CameraQuality.ceilingKbps(ctx);"));
        assertTrue(max.contains("applyNetworkVideoBitrateCap(ctx, ceiling)"));
        assertTrue(body(helper, "public static void applyGlobalVideoBitrateFromPrefs(Context ctx)")
                           .contains("GLOBAL_VIDEO_BITRATE = videoStartBitrate(ctx);"));
        assertTrue(body(helper, "public static void adaptVideoBitrateFromSuggestion(long suggestedVideoBitrate)")
                           .contains("int qualityMax = videoMaxBitrate(context_s);"));
        final String bounds = body(java("CallingActivity.java"), "public static void set_min_and_max_video_bitrate()");
        assertTrue(bounds.contains("int value1 = CameraQuality.ceilingKbps(context_s);"));
        assertFalse(bounds.contains("value1 * 2"));
        assertFalse(bounds.contains("value1 * 1.5"));
        assertTrue(bounds.contains("applyNetworkVideoBitrateCap(context_s, value1)"));
        // The one ceiling of 1200 kbit/s went.
        assertFalse(java("TRIFAGlobals.java").contains("VIDEO_CALL_MAX_BITRATE"));
        final String quality = java("CameraQuality.java");
        assertTrue(body(quality, "static int ceilingKbps(@Nullable final Context context)").contains(
                "return ceilingKbps(MainActivity.PREF__video_cam_resolution, fullHdAvailable(context));"));
    }

    /**
     * Task 55: a mobile link keeps its ceilings, 1000 kbit/s and 400 on a slow one; Wi-Fi, a cable and a network the
     * phone does not name take those of Camera quality (it took the mobile one).
     */
    @Test
    public void aNetworkThePhoneDoesNotNameTakesTheCeilingsOfWifi()
    {
        final String cap = body(java("HelperGeneric.java"),
                                "public static int applyNetworkVideoBitrateCap(Context ctx, int bitrate)");
        assertEquals(1, count(cap, "VIDEO_BITRATE_CELLULAR_CEILING"));
        assertEquals(1, count(cap, "VIDEO_BITRATE_3G_CEILING"));
        assertEquals(5, count(cap, "return Math.min(bitrate, VIDEO_BITRATE_WIFI_CEILING);"));
        assertTrue(cap.indexOf("VIDEO_BITRATE_CELLULAR_CEILING")
                   > cap.indexOf("if (nc.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR))"));
        assertTrue(cap.trim().endsWith("return Math.min(bitrate, VIDEO_BITRATE_WIFI_CEILING);"));
    }

    /** Task 55: HD by default, Full HD by choice; Standard went, a kept one reads as HD and is written so. */
    @Test
    public void theCameraIsHdByDefaultOrFullHd()
    {
        final String camera = java("CameraWrapper.java");
        assertTrue(camera.contains("final int[] size = CameraQuality.previewSize(PREF__video_cam_resolution, "
                                   + "sizesOf(CameraSurfacePreview.mSupportedPreviewSizes));"));
        assertTrue(camera.contains("mCameraParamters.setPreviewSize(size[0], size[1]);"));
        assertFalse(camera.contains("int IMAGE_WIDTH = 640;"));
        assertEquals("1", defaultOf(read(RES + "xml/pref_general.xml"), "video_cam_resolution"));
        assertTrue(java("MainActivity.java").contains("static int PREF__video_cam_resolution = 1;"));
        final String reads = settingsRead();
        assertEquals(1, count(reads, "final String camera = settings.getString(\"video_cam_resolution\", "
                                     + "String.valueOf(CameraQuality.HD));"));
        assertEquals(1, count(reads, "PREF__video_cam_resolution = CameraQuality.choice(camera);"));
        assertEquals(1, count(reads, "settings.edit().putString(\"video_cam_resolution\", "
                                     + "String.valueOf(PREF__video_cam_resolution)).apply();"));
        for (final String language : LANGUAGES)
        {
            assertEquals(language, 2, items(read(RES + language + "/strings_air_settings.xml"),
                                             "air_pref_resolution_entries"));
            assertNotNull(language, string(language, "air_pref_resolution_full_hd_unavailable"));
        }
        // The stored values are English only (StoredValuesTest): HD is 1, Full HD 2, as before VI2.
        assertEquals("<item>1</item><item>2</item>",
                     itemsText(read(RES + "values/strings.xml"), "pref_video_cam_resolution_values"));
        assertEquals("<item>HD</item><item>Full HD</item>",
                     itemsText(read(RES + "values/strings_air_settings.xml"), "air_pref_resolution_entries"));
        assertEquals("Camera quality", string("values", "air_pref_resolution_title"));
        assertEquals("For calls and for videos you record in Khandaq. Full HD is sharper and takes more data; a call "
                     + "still sends what the network carries. Applies from the next call.",
                     string("values", "air_pref_resolution_summary"));
        assertEquals("Full HD is not available on this device.",
                     string("values", "air_pref_resolution_full_hd_unavailable"));
    }

    /**
     * Task 55: every frame of the camera goes out through one place, where the ladder of the call (CallVideoLadder)
     * gives its size and the encode is timed; a new call starts the ladder afresh.
     */
    @Test
    public void everyFrameOfTheCameraGoesOutThroughTheLadder()
    {
        final String camera = java("CameraWrapper.java");
        assertEquals(1, count(camera, "HelperGeneric.toxav_video_send_frame_uv_reversed_wrapper("));
        assertEquals(1, count(camera, "HelperGeneric.toxav_video_send_frame_wrapper("));
        assertEquals(1, count(camera, "MainActivity.video_buffer_2.put("));
        assertEquals("the four turns of the camera and the method", 5, count(camera, "send_frame("));
        final String send = body(camera,
                                 "private void send_frame(final byte[] frame, final int width, final int height)");
        assertTrue(send.contains("final int side = Callstate.video_ladder.shortSide(Math.min(width, height), "
                                 + "Callstate.video_bitrate, SystemClock.elapsedRealtime());"));
        assertTrue(send.contains("final int[] size = CallVideoLadder.size(width, height, side);"));
        assertTrue(send.contains("SCALE.scale(frame, width, height, data_small, size[0], size[1], "
                                 + "!\"YV12\".equals(PREF__camera_get_preview_format));"));
        assertTrue(send.contains("Callstate.video_ladder.encoded((System.nanoTime() - start) / 1_000_000L);"));
        assertTrue(send.indexOf("if (!hardware)") < send.indexOf("Callstate.video_ladder.encoded("));
        assertTrue(body(java("Callstate.java"), "static void reset_values()").contains("video_ladder.reset();"));
    }

    /**
     * Task 55: the frame that brings a new size is not drawn. Its buffer is new and empty (allocate_video_buffer_1),
     * drawn green; the picture before it stays until the next frame.
     */
    @Test
    public void theFrameThatBringsANewSizeIsNotDrawn()
    {
        final String receive = body(java("MainActivity.java"),
                                    "static void android_toxav_callback_video_receive_frame_cb_method(");
        final int allocate = receive.indexOf("allocate_video_buffer_1((int) frame_width_px, (int) frame_height_px, "
                                             + "ystride, ustride, vstride);");
        final int back = receive.indexOf("Callstate.vstride = vstride; return; }");
        assertTrue(allocate > 0);
        assertTrue(back > allocate);
        assertTrue(back < receive.indexOf("semaphore_videoout_bitmap.tryAcquire()"));
    }

    private static int items(final String resources, final String array)
    {
        final int at = resources.indexOf("<string-array name=\"" + array + "\"");
        assertTrue(array, at >= 0);
        return count(resources.substring(at, resources.indexOf("</string-array>", at)), "<item>");
    }

    /** The items of a string array as written, spaces between them removed. */
    private static String itemsText(final String resources, final String array)
    {
        final int at = resources.indexOf("<string-array name=\"" + array + "\"");
        assertTrue(array, at >= 0);
        final String inside = resources.substring(resources.indexOf('>', at) + 1,
                                                  resources.indexOf("</string-array>", at));
        return inside.replaceAll(">\\s+<", "><").trim();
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
     * kit's check rows under its name with its line as the footnote, and Camera quality is the kit's segment of HD and
     * Full HD under its name; each writes what the choice of its dialog wrote. Echo and noise stay two switches with
     * their lines; the headings Call sound and Call video give way to the names of the lists, as on iOS. Task 55: Full
     * HD where the camera of calls cannot give it takes no tap and a line under it says so; a kept one shows as HD.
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
        assertTrue(place.contains("AirScreenKit.segment( context, preference.getTitle(), "
                                  + "Arrays.copyOf(entries, count), shownIndex(preference, unavailable),"));
        assertTrue(place.contains("AirScreenKit.showSegment(segment, shownIndex(preference, unavailable)); "
                                  + "showEnabled(segment, preference.isEnabled()); "
                                  + "AirScreenKit.segmentOptionOff(segment, unavailable);"));
        assertTrue(place.contains("final int unavailable = \"video_cam_resolution\".equals(preference.getKey()) "
                                  + "&& !CameraQuality.fullHdAvailable(context) "
                                  + "? preference.findIndexOfValue(String.valueOf(CameraQuality.FULL_HD)) : -1;"));
        assertTrue(place.contains("AirScreenKit.note(context, "
                                  + "getString(R.string.air_pref_resolution_full_hd_unavailable))"));
        assertTrue(place.contains("AirScreenKit.addSection(column, preference.getTitle(), preference.getSummary(), "
                                  + "choices, line);"));
        assertTrue(body(settings,
                        "private static int shownIndex(final ListPreference preference, final int unavailable)")
                           .contains("return (index >= 0 && index == unavailable) "
                                     + "? preference.findIndexOfValue(String.valueOf(CameraQuality.HD)) : index;"));
        // An option that is off takes no tap, in the well and as a radio row.
        final String kit = java("AirScreenKit.java");
        assertTrue(body(kit, "static void segmentOptionOff(final View segment, final int index)")
                           .contains("((SegmentChoice) segment).off(index);"));
        assertTrue(body(kit, "private void pick(final int index, final SegmentListener listener)")
                           .contains("if (options[index].isSelected() || !options[index].isEnabled())"));
        // The same writes and guards as the dialog's choice (pick).
        assertTrue(body(settings, "private void choose(final ListPreference preference, final String value)").contains(
                "if (takesTaps(preference) && !value.equals(preference.getValue()) && accepts(preference, value)) "
                + "{ preference.setValue(value); } refreshAirRows();"));
        // Two entries make the segment: HD and Full HD.
        assertEquals(2, items(read(RES + "values/strings_air_settings.xml"), "air_pref_resolution_entries"));
    }
}
