package com.zoffcc.applications.trifa;

import android.app.Application;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.SettingsParitySource.RES;
import static com.zoffcc.applications.trifa.SettingsParitySource.body;
import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static com.zoffcc.applications.trifa.SettingsParitySource.read;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 25, batch 0; docs/APP-LANGUAGES.md, 2.1 and 5): every list of the languages Android offers comes from
 * tools/app-languages/offered.json through the generated AppLanguageList: the picker of Settings and the old one of
 * the maintenance screen, the phone's language followed at the first start, the translations the APK keeps
 * (languages.gradle) and the phone's per-app language (locales_config.xml). A language enters none of them before
 * offered.json lists it, which the checker allows only for a language whole on Android (the gate). Robolectric, for
 * the locales of the platform.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class LanguageListsTest
{
    private static final String OFFERED_JSON = "../../../tools/app-languages/offered.json";
    private static final String VECTORS_JSON = "../../../tools/app-languages/system_language_vectors.json";

    /**
     * offered.json "android", as resource folders name the languages: zh as zh-rCN, id as in, pnb as pa-rPK (the
     * names system_language_vectors.json "codes" gives Android).
     */
    private static List<String> offeredFolders()
    {
        final JsonArray android = JsonParser.parseString(file(OFFERED_JSON)).getAsJsonObject().getAsJsonArray("android");
        final JsonObject names = JsonParser.parseString(file(VECTORS_JSON)).getAsJsonObject().getAsJsonObject("codes")
                                           .getAsJsonObject("android");
        assertEquals("zh-rCN", names.get("zh").getAsString());
        final List<String> folders = new ArrayList<>();
        for (final JsonElement code : android)
        {
            final String c = code.getAsString();
            folders.add(names.has(c) ? names.get(c).getAsString() : c);
        }
        assertTrue(folders.contains("en"));
        return folders;
    }

    @Test
    public void the_languages_offered_are_those_of_offered_json()
    {
        assertEquals(offeredFolders(), Arrays.asList(AppLanguageList.OFFERED));
        assertArrayEquals(AppLanguageList.OFFERED, AppLocaleHelper.SUPPORTED_LANG_CODES);
        assertEquals(AppLanguageList.OFFERED.length, AppLanguageList.OFFERED_NATIVE_NAMES.length);
    }

    @Test
    public void the_pickers_offer_match_system_then_exactly_the_languages_offered_in_their_own_words()
    {
        final List<String> codes = new ArrayList<>();
        codes.add(AppLocaleHelper.FOLLOW_SYSTEM);
        codes.addAll(offeredFolders());
        assertEquals(codes, Arrays.asList(AppLocaleHelper.CHOICE_CODES));
        final String[] names = AppLocaleHelper.choiceNames("Match system");
        assertEquals(AppLocaleHelper.CHOICE_CODES.length, names.length);
        assertEquals("Match system", names[0]);
        for (int i = 0; i < AppLanguageList.OFFERED.length; i++)
        {
            assertEquals(AppLanguageList.OFFERED_NATIVE_NAMES[i], names[i + 1]);
        }
        // The old picker of the maintenance screen offers the same, by position.
        final String old = java("SelectLanguageActivity.java");
        assertTrue(old.contains(
                "final String[] choices = AppLocaleHelper.choiceNames(getString(R.string.air_settings_language_system));"));
        assertTrue(old.contains("final String code = AppLocaleHelper.CHOICE_CODES[position];"));
        assertFalse(old.contains("\"de\""));
        assertFalse(java("SettingsTabFragment.java").contains("LANG_NATIVE_NAMES"));
    }

    @Test
    public void the_apk_and_the_phone_settings_take_the_same_list()
    {
        final String gradle = read("languages.gradle");
        final Matcher resConfigs = Pattern.compile("resConfigs ([^\\n]*)").matcher(gradle);
        assertTrue(resConfigs.find());
        final List<String> kept = new ArrayList<>();
        for (final String one : resConfigs.group(1).split(","))
        {
            kept.add(one.trim().replace("\"", ""));
        }
        assertEquals(offeredFolders(), kept);
        final String build = read("build.gradle");
        assertTrue(build.contains("apply from: 'languages.gradle'"));
        assertFalse(build.contains("resConfigs \""));

        final Matcher locale = Pattern.compile("<locale android:name=\"([^\"]+)\"").matcher(read(RES + "xml/locales_config.xml"));
        final List<String> tags = new ArrayList<>();
        while (locale.find())
        {
            tags.add(locale.group(1));
        }
        final List<String> expected = new ArrayList<>();
        for (final String folder : offeredFolders())
        {
            expected.add(AppLocaleHelper.toLanguageTag(folder));
        }
        assertEquals(expected, tags);
    }

    @Test
    public void the_tags_of_the_folders()
    {
        assertEquals("zh-CN", AppLocaleHelper.toLanguageTag("zh-rCN"));
        assertEquals("pt-BR", AppLocaleHelper.toLanguageTag("pt-rBR"));
        assertEquals("id", AppLocaleHelper.toLanguageTag("in"));
        assertEquals("fa", AppLocaleHelper.toLanguageTag("fa"));
        assertEquals(Locale.SIMPLIFIED_CHINESE, AppLocaleHelper.localeForCode("zh-rCN"));
        assertEquals(Locale.ENGLISH, AppLocaleHelper.localeForCode("en"));
    }

    @Test
    public void the_first_start_follows_a_phone_in_a_language_offered_and_reads_english_otherwise()
    {
        for (final String folder : AppLanguageList.OFFERED)
        {
            final Locale phone = Locale.forLanguageTag(AppLocaleHelper.toLanguageTag(folder));
            assertEquals(folder, AppLocaleHelper.localeForCode(folder).getLanguage(),
                         AppLocaleHelper.startupLocaleFor(phone).getLanguage());
        }
        assertEquals(new Locale("ru").getLanguage(),
                     AppLocaleHelper.startupLocaleFor(Locale.forLanguageTag("ru-RU")).getLanguage());
        // Any Chinese is the Simplified the app is written in.
        assertEquals(Locale.SIMPLIFIED_CHINESE, AppLocaleHelper.startupLocaleFor(Locale.forLanguageTag("zh-TW")));
        // A language outside the set (Hebrew, Korean) is never offered: English, whichever languages offered.json lists.
        assertEquals(Locale.ENGLISH, AppLocaleHelper.startupLocaleFor(Locale.forLanguageTag("he-IL")));
        assertEquals(Locale.ENGLISH, AppLocaleHelper.startupLocaleFor(Locale.forLanguageTag("ko-KR")));
        assertEquals(Locale.ENGLISH, AppLocaleHelper.startupLocaleFor(null));
    }

    @Test
    public void the_call_words_are_read_in_every_language_offered()
    {
        assertTrue(body(java("HelperCall.java"), "private static String[][] callWords(final Context context)")
                           .contains("final String[] codes = AppLocaleHelper.SUPPORTED_LANG_CODES;"));
    }

    private static String file(final String name)
    {
        for (final String root : new String[]{"", "../"})
        {
            final File f = new File(root + name);
            if (f.isFile())
            {
                try
                {
                    return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
                }
                catch (IOException e)
                {
                    throw new AssertionError(name + ": " + e.getMessage());
                }
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }
}
