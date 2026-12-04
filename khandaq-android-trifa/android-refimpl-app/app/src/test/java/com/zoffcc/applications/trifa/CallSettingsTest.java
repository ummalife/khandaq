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
        final String processing = body(java("CallingActivity.java"), "static void applyCallAudioProcessing(boolean speaker)");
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
        assertEquals(2, count(main, "PREF__use_software_aec = settings.getBoolean(\"aec_active\", true);"));
        assertEquals(2, count(main, "PREF__rnnoise_active = settings.getBoolean(\"rnnoise_active\", true);"));
        assertTrue(main.contains("static boolean PREF__rnnoise_active = true;"));
        assertTrue(main.contains("static boolean PREF__use_software_aec = true;"));
        for (final String language : LANGUAGES)
        {
            assertNotNull(language, string(language, "air_pref_echo_title"));
            assertNotNull(language, string(language, "air_pref_echo_summary"));
        }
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
}
