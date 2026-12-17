package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.Arrays;

import static com.zoffcc.applications.trifa.SettingsParitySource.LANGUAGES;
import static com.zoffcc.applications.trifa.SettingsParitySource.body;
import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static com.zoffcc.applications.trifa.SettingsParitySource.string;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 19C, SET-07): Settings, Language offers Match system first, then English, Russian, Arabic and Chinese.
 * Once a language was picked the app kept it, with no way back to the phone's language.
 */
public class LanguageMatchSystemTest
{
    @Test
    public void match_system_comes_first_then_the_languages_offered()
    {
        // In the order of tools/app-languages/offered.json (LanguageListsTest), whichever languages it lists.
        final String[] expected = new String[AppLanguageList.OFFERED.length + 1];
        expected[0] = "_default_";
        System.arraycopy(AppLanguageList.OFFERED, 0, expected, 1, AppLanguageList.OFFERED.length);
        assertArrayEquals(expected, AppLocaleHelper.CHOICE_CODES);
        assertArrayEquals(new String[]{"_default_", "ru", "en", "ar"}, Arrays.copyOf(AppLocaleHelper.CHOICE_CODES, 4));
        assertEquals(AppLocaleHelper.FOLLOW_SYSTEM, AppLocaleHelper.CHOICE_CODES[0]);
    }

    @Test
    public void the_row_marks_match_system_while_the_app_follows_the_phone()
    {
        assertEquals(0, AppLocaleHelper.choiceIndex(true, "ru"));
        assertEquals(1, AppLocaleHelper.choiceIndex(false, "ru"));
        assertEquals(2, AppLocaleHelper.choiceIndex(false, "en"));
        assertEquals(3, AppLocaleHelper.choiceIndex(false, "ar"));
        // Every language offered is the row of its place, whichever languages offered.json lists.
        for (int i = 0; i < AppLanguageList.OFFERED.length; i++)
        {
            assertEquals(AppLanguageList.OFFERED[i], i + 1, AppLocaleHelper.choiceIndex(false, AppLanguageList.OFFERED[i]));
        }
        // A code the picker does not offer (one outside the set) reads as English, the language the app then shows.
        assertEquals(2, AppLocaleHelper.choiceIndex(false, "he"));
    }

    @Test
    public void the_picker_applies_the_choice_it_shows()
    {
        final String settings = java("SettingsTabFragment.java");
        final String row = body(settings, "private AirSettingRow languageRow(final Context context)");
        assertTrue(row.contains("final String[] choices = languageChoices(); row.setValue(choices[currentLanguageChoice()]);"));
        // KHANDAQ (redesign v2, C11): the row opens the kit's page of the languages, which applies the choice.
        assertTrue(row.contains("if (Callstate.state != 0) { return; } "
                                + "startActivity(new Intent(context, AirLanguageActivity.class));"));
        final String page = java("AirLanguageActivity.java");
        assertTrue(page.contains("final String[] names = AppLocaleHelper.choiceNames("
                                 + "getString(R.string.air_settings_language_system));"));
        assertTrue(page.contains("if (Callstate.state != 0 || which == current) { return; }"));
        assertTrue(page.contains("AppLocaleHelper.applyLocaleAndRestart(this, AppLocaleHelper.CHOICE_CODES[which], true);"));
        assertTrue(body(settings, "private String[] languageChoices()").contains(
                "return AppLocaleHelper.choiceNames(getString(R.string.air_settings_language_system));"));
        // Following the phone is what applyLocaleAndRestart already does for this code.
        assertTrue(java("AppLocaleHelper.java").contains("if (\"_default_\".equals(code))"));
    }

    @Test
    public void match_system_speaks_in_all_four_languages_with_the_words_of_the_theme()
    {
        final String[] words = {"Match system", "Как в системе", "حسب النظام", "跟随系统"};
        for (int i = 0; i < LANGUAGES.length; i++)
        {
            assertEquals(LANGUAGES[i], words[i], string(LANGUAGES[i], "air_settings_language_system"));
        }
    }
}
