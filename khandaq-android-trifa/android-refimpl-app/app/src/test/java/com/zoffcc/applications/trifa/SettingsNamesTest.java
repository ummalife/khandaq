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
            // KHANDAQ (task 18, A6): Notification content and its levels, as the desktop has them since D6.
            {"air_settings_notify_level", "Notification content"},
            {"air_notify_level_no_text", "No text"},
            {"air_notify_level_no_sender", "No sender name"},
            {"air_settings_notify_level_note", "No text names who wrote and keeps the words out. No sender name shows the"
                                               + " words without the name, the group or the photo, though the words"
                                               + " themselves can tell who wrote them. Off shows nothing for this"
                                               + " profile."},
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

    /**
     * KHANDAQ (task 18, A6): the note of Notification content names the levels it explains by their own words, in
     * every language, and says that the words themselves can tell who wrote them (DESIGN-spaces.md 9.2).
     */
    @Test
    public void the_note_of_the_levels_names_them_by_their_words()
    {
        assertTrue(java("SettingsTabFragment.java").contains(
                "row.detail(getString(R.string.air_settings_notify_level_note));"));
        for (final String[] language : LANGUAGES)
        {
            final String note = string(language[0], "air_settings_notify_level_note");
            for (final String level : new String[]{"air_notify_level_no_text", "air_notify_level_no_sender",
                                                   "air_notify_level_off"})
            {
                final String word = string(language[0], level);
                assertTrue(language[0] + " " + level, note.contains(word));
            }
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
                "<string-arrayname=\"air_pref_call_quality_entries\"><item>High</item><item>Medium</item>"
                + "<item>Low</item></string-array>"));
        assertTrue(all.replaceAll("\\s+", "").contains(
                "<string-arrayname=\"pref_higher_audio_quality_values\"translatable=\"false\"><item>2</item>"
                + "<item>1</item><item>0</item></string-array>"));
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
