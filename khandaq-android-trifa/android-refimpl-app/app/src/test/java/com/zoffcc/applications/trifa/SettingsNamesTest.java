package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.SettingsParitySource.body;
import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static com.zoffcc.applications.trifa.SettingsParitySource.read;
import static com.zoffcc.applications.trifa.SettingsParitySource.string;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 19C, G-31): a setting has the same name on Android as on iOS and the desktop, in the four languages,
 * so a person who moves from one to the other finds it under the words they know. The names are read from the other
 * clients' own files.
 */
public class SettingsNamesTest
{
    private static final String[][] LANGUAGES = {{"values", "en", "en"}, {"values-ru", "ru", "ru"},
                                                 {"values-ar", "ar", "ar"}, {"values-zh-rCN", "zh", "zh_CN"}};
    /** An Android string, and the key of the same words on iOS. */
    private static final String[][] AS_ON_IOS = {
            {"settings_notif_preview", "air_settings_preview"},
            {"air_settings_preview_note", "air_settings_preview_note"},
            {"air_pref_group_notes_title", "settings_group_system_messages"},
            {"air_settings_transfer", "air_settings_transfer"},
            {"settings_faq", "settings_faq"},
            {"air_settings_appearance", "air_settings_appearance"},
            {"air_settings_notifications", "air_settings_notifications"},
            {"air_settings_sounds", "air_settings_sounds"},
            {"air_privacy_title", "air_privacy_title"},
            {"air_settings_network", "air_settings_network"},
            {"air_settings_about", "settings_about"},
            {"air_settings_debug", "air_settings_debug"},
            {"settings_language", "settings_language"}};
    /** An Android string, and the words of the desktop for the same row. */
    private static final String[][] AS_ON_THE_DESKTOP = {
            {"air_pref_call_quality_title", "Audio quality"},
            {"air_settings_calls", "Calls"},
            {"air_settings_startup", "Startup"}};

    private static String ios(final String language, final String key)
    {
        final Matcher found = Pattern.compile("^\"" + Pattern.quote(key) + "\"\\s*=\\s*\"(.*)\";$", Pattern.MULTILINE)
                                     .matcher(read("../../../khandaq-ios/Antidote/" + language
                                                   + ".lproj/Localizable.strings"));
        return found.find() ? found.group(1) : null;
    }

    private static String desktop(final String language, final String source)
    {
        if ("en".equals(language))
        {
            return source;
        }
        final Matcher found = Pattern.compile("<source>" + Pattern.quote(source)
                                              + "</source>\\s*(?:<comment>[^<]*</comment>\\s*)?"
                                              + "<translation[^>]*>([^<]*)</translation>")
                                     .matcher(read("../../../khandaq-desktop/translations/" + language + ".ts"));
        return found.find() ? found.group(1) : null;
    }

    @Test
    public void the_names_are_those_of_ios()
    {
        for (final String[] pair : AS_ON_IOS)
        {
            for (final String[] language : LANGUAGES)
            {
                final String theirs = ios(language[1], pair[1]);
                assertNotNull(language[1] + " " + pair[1], theirs);
                assertEquals(language[0] + " " + pair[0], theirs, string(language[0], pair[0]));
            }
        }
    }

    @Test
    public void the_names_are_those_of_the_desktop()
    {
        for (final String[] pair : AS_ON_THE_DESKTOP)
        {
            for (final String[] language : LANGUAGES)
            {
                final String theirs = desktop(language[2], pair[1]);
                assertNotNull(language[2] + " " + pair[1], theirs);
                assertEquals(language[0] + " " + pair[0], theirs, string(language[0], pair[0]));
            }
        }
    }

    @Test
    public void show_message_text_says_what_it_shows_and_the_notification_says_those_words()
    {
        assertTrue(body(java("SettingsTabFragment.java"), "private void addNotificationRows(").contains(
                "preview.detail(getString(R.string.air_settings_preview_note));"));
        // Without the text a notification says the words the note quotes.
        for (final String[] language : LANGUAGES)
        {
            final String generic = string(language[0], "MainActivity_notification_new_message2");
            final String note = string(language[0], "air_settings_preview_note");
            assertTrue(language[0] + " " + generic, note.contains("“" + generic + "”") || note.contains("«" + generic + "»"));
        }
    }

    /**
     * SET-14: the licences are Licenses on every client, in the words of the four languages; Android said Open source
     * licenses, iOS Acknowledgements and the desktop License.
     */
    @Test
    public void the_licences_are_licenses_in_every_language()
    {
        final String[] words = {"Licenses", "Лицензии", "التراخيص", "许可证"};
        for (int i = 0; i < LANGUAGES.length; i++)
        {
            assertEquals(LANGUAGES[i][0], words[i], string(LANGUAGES[i][0], "Aboutpage_opensource"));
        }
        assertTrue(body(java("Aboutpage.java"), "private void addLegalSection()").contains(
                "new AirSettingRow(this, getString(R.string.Aboutpage_opensource), true);"));
    }

    @Test
    public void audio_quality_lists_high_first_and_keeps_the_stored_values()
    {
        final String all = allValues();
        assertTrue(all.replaceAll("\\s+", "").contains(
                "<string-arrayname=\"air_pref_call_quality_entries\"><item>High</item><item>Normal</item>"
                + "<item>Low</item></string-array>"));
        assertTrue(all.replaceAll("\\s+", "").contains(
                "<string-arrayname=\"pref_higher_audio_quality_values\"><item>2</item><item>1</item><item>0</item>"
                + "</string-array>"));
        assertEquals("Высокое", firstItem("values-ru"));
        assertEquals("عالية", firstItem("values-ar"));
        assertEquals("高", firstItem("values-zh-rCN"));
    }

    private static String allValues()
    {
        final StringBuilder all = new StringBuilder();
        final java.io.File[] files = new java.io.File(SettingsParitySource.RES + "values")
                .listFiles((dir, name) -> name.endsWith(".xml"));
        assertNotNull(files);
        for (final java.io.File file : files)
        {
            all.append(read(SettingsParitySource.RES + "values/" + file.getName()));
        }
        return all.toString();
    }

    private static String firstItem(final String folder)
    {
        final java.io.File[] files = new java.io.File(SettingsParitySource.RES + folder)
                .listFiles((dir, name) -> name.endsWith(".xml"));
        assertNotNull(files);
        for (final java.io.File file : files)
        {
            final Matcher found = Pattern.compile("<string-array name=\"air_pref_call_quality_entries\">\\s*<item>([^<]*)"
                                                  + "</item>").matcher(read(SettingsParitySource.RES + folder + "/"
                                                                            + file.getName()));
            if (found.find())
            {
                return found.group(1);
            }
        }
        return null;
    }
}
