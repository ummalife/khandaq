package com.zoffcc.applications.trifa;

import android.app.Application;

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
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static com.zoffcc.applications.trifa.SettingsParitySource.JAVA;
import static com.zoffcc.applications.trifa.SettingsParitySource.body;
import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static com.zoffcc.applications.trifa.SettingsParitySource.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (docs/APP-LANGUAGES.md 2.1 and 9, 09.12.2026): the language of the phone names a language of the set by the
 * rule over the tags of languages.json, not by its first subtag, the same in the three clients and on the site. Every
 * case of tools/app-languages/system_language_vectors.json (read from the repository), with its offered list as
 * Android names the languages; then the locales Android itself holds (Punjabi in Shahmukhi is pa-PK here) and the
 * places that ask. Robolectric, for the locales of the platform.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class SystemLanguageVectorsTest
{
    private static final String ROOT = "../../../";

    private static JsonObject vectors() throws IOException
    {
        final File file = new File(ROOT + "tools/app-languages/system_language_vectors.json");
        assertTrue("read from the repository: " + file.getAbsolutePath(), file.isFile());
        return JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                         .getAsJsonObject();
    }

    /** The set's code to Android's resource folder code, where they differ (vectors "codes" "android"). */
    private static Map<String, String> folders(final JsonObject vectors)
    {
        final Map<String, String> out = new HashMap<>();
        for (final Map.Entry<String, JsonElement> entry : vectors.getAsJsonObject("codes").getAsJsonObject("android")
                                                                 .entrySet())
        {
            out.put(entry.getKey(), entry.getValue().getAsString());
        }
        return out;
    }

    private static List<String> strings(final JsonElement array)
    {
        final List<String> out = new ArrayList<>();
        for (final JsonElement element : array.getAsJsonArray())
        {
            out.add(element.getAsString());
        }
        return out;
    }

    private static String folder(final Map<String, String> folders, final String code)
    {
        return folders.containsKey(code) ? folders.get(code) : code;
    }

    @Test
    public void every_case_of_the_vectors_with_its_offered_languages() throws Exception
    {
        final JsonObject vectors = vectors();
        final Map<String, String> folders = folders(vectors);
        final List<String> wrong = new ArrayList<>();
        int checked = 0;
        for (final JsonElement element : vectors.getAsJsonArray("cases"))
        {
            final JsonObject spec = element.getAsJsonObject();
            final List<String> codes = spec.has("offered") ? strings(spec.get("offered"))
                                                          : Arrays.asList(AppLanguageList.LANGUAGES);
            final String[] offered = new String[codes.size()];
            for (int i = 0; i < offered.length; i++)
            {
                offered[i] = folder(folders, codes.get(i));
            }
            final String expected = folder(folders, spec.get("expect").getAsString());
            final String answer = AppLanguages.systemLanguage(strings(spec.get("tags")), offered);
            if (!expected.equals(answer))
            {
                wrong.add(spec.get("why").getAsString() + ": " + spec.get("tags") + " is " + answer + ", not "
                          + expected);
            }
            checked++;
        }
        // Every case that fails is named at once.
        assertEquals(new ArrayList<String>(), wrong);
        assertTrue("the vectors hold the cases of the five and of the 32", checked >= 33);
    }

    @Test
    public void the_vectors_name_the_languages_as_the_generated_list_does() throws Exception
    {
        final Map<String, String> folders = folders(vectors());
        final Map<String, String> differ = new HashMap<>();
        for (int i = 0; i < AppLanguageList.LANGUAGES.length; i++)
        {
            if (!AppLanguageList.LANGUAGES[i].equals(AppLanguageList.QUALIFIERS[i]))
            {
                differ.put(AppLanguageList.LANGUAGES[i], AppLanguageList.QUALIFIERS[i]);
            }
        }
        assertEquals(folders, differ);
        assertEquals("pa-rPK", differ.get("pnb"));
    }

    @Test
    public void a_locale_of_the_phone_names_its_language_by_the_tags()
    {
        // Punjabi in Shahmukhi as Android holds it (Lingver keeps language and country), and with its script.
        assertEquals("pnb", AppLanguages.code(new Locale("pa", "PK")));
        assertEquals("pnb", AppLanguages.code(Locale.forLanguageTag("pa-Arab-PK")));
        assertEquals("pnb", AppLanguages.code(Locale.forLanguageTag("pa-Arab-PK-u-nu-arabext")));
        assertEquals("pnb", AppLanguages.code(Locale.forLanguageTag("pnb")));
        assertEquals("pnb", AppLanguages.code(AppLocaleHelper.localeForCode("pa-rPK")));
        // Gurmukhi is no language of the set, nor are Central Kurdish and Sindhi in Devanagari.
        for (final String tag : new String[]{"pa", "pa-IN", "pa-Guru-IN", "ku-Arab-IQ", "ckb-IQ", "sd-Deva-IN", "kur",
                                             "xx", "und"})
        {
            assertNull(tag, AppLanguages.code(Locale.forLanguageTag(tag)));
            assertEquals(tag, -1, AppLanguages.index(Locale.forLanguageTag(tag)));
        }
        assertEquals("ku", AppLanguages.code(Locale.forLanguageTag("ku-TR")));
        assertEquals("ku", AppLanguages.code(Locale.forLanguageTag("ku-Latn-TR")));
        assertEquals("sd", AppLanguages.code(Locale.forLanguageTag("sd-PK")));
        assertEquals("sd", AppLanguages.code(Locale.forLanguageTag("sd-Arab-PK")));
        assertEquals("ug", AppLanguages.code(Locale.forLanguageTag("ug-CN")));
        assertEquals("yo", AppLanguages.code(Locale.forLanguageTag("yo-BJ")));
        // The 32 as before: any Chinese, Portuguese of Portugal, Indonesian under its old ISO code.
        assertEquals("zh", AppLanguages.code(Locale.forLanguageTag("zh-Hant-TW")));
        assertEquals("pt", AppLanguages.code(Locale.forLanguageTag("pt-PT")));
        assertEquals("uz", AppLanguages.code(Locale.forLanguageTag("uz-Cyrl-UZ")));
        assertEquals("id", AppLanguages.code(new Locale("in")));
        assertEquals("id", AppLanguages.code(new Locale("in", "ID")));
        assertEquals(AppLanguages.index(Locale.forLanguageTag("id")), AppLanguages.index("in-ID"));
        assertNull(AppLanguages.code(null));
        // Each language of the set by the locale Android names it with.
        for (int i = 0; i < AppLanguageList.LANGUAGES.length; i++)
        {
            assertEquals(AppLanguageList.QUALIFIERS[i], i,
                         AppLanguages.index(AppLocaleHelper.localeForCode(AppLanguageList.QUALIFIERS[i])));
        }
    }

    @Test
    public void the_first_start_and_the_settings_row_ask_by_the_rule()
    {
        final boolean punjabi = Arrays.asList(AppLocaleHelper.SUPPORTED_LANG_CODES).contains("pa-rPK");
        assertEquals(punjabi ? new Locale("pa", "PK") : Locale.ENGLISH,
                     AppLocaleHelper.startupLocaleFor(Locale.forLanguageTag("pa-Arab-PK")));
        assertEquals(Locale.ENGLISH, AppLocaleHelper.startupLocaleFor(Locale.forLanguageTag("pa-IN")));
        assertEquals(Locale.ENGLISH, AppLocaleHelper.startupLocaleFor(Locale.forLanguageTag("ku-Arab-IQ")));
        // The phone's list in its order: past a tag that names none, past Gurmukhi.
        assertEquals(new Locale("ur"), AppLocaleHelper.startupLocaleForTags(new String[]{"pa-Guru-IN", "ur-PK"}));
        assertEquals(Locale.SIMPLIFIED_CHINESE,
                     AppLocaleHelper.startupLocaleForTags(new String[]{"xx-YY", "zh-Hant-TW"}));
        assertEquals(Locale.ENGLISH, AppLocaleHelper.startupLocaleForTags(new String[0]));
        final String helper = java("AppLocaleHelper.java");
        assertTrue(body(helper, "public static String currentLangCode()").contains(
                "return AppLanguages.systemLanguage(Collections.singletonList(tag), SUPPORTED_LANG_CODES);"));
        assertTrue(body(helper, "static Locale startupLocaleForTags(final String[] tags)").contains(
                "return localeForCode(AppLanguages.systemLanguage(Arrays.asList(tags), SUPPORTED_LANG_CODES));"));
        // The phone's own choice for Khandaq (Android 13) is read whole, in its order.
        assertTrue(body(helper, "static boolean adoptPhoneAppLanguage(@NonNull final Context context)").contains(
                "final Locale locale = startupLocaleForTags(chosen.toLanguageTags().split(\",\"));"));
    }

    @Test
    public void no_code_of_the_set_is_compared_with_a_first_subtag()
    {
        // getLanguage() is "pa" for the set's pnb and "ku" for Central Kurdish: what names a language of the set is
        // AppLanguages. Left: two locales compared with each other, and a line of the log.
        final List<String> found = new ArrayList<>();
        final File[] files = new File(new File("").getAbsoluteFile(), JAVA).listFiles((d, n) -> n.endsWith(".java"));
        assertTrue(files != null && files.length > 100);
        for (final File f : files)
        {
            final String code = AntispamOnRequestTest.code(read(JAVA + f.getName()));
            for (final String line : code.split("\n"))
            {
                if (line.contains("getLanguage()"))
                {
                    found.add(f.getName() + ": " + line.trim());
                }
            }
        }
        Collections.sort(found);
        final List<String> allowed = new ArrayList<>();
        allowed.add("AppLocaleHelper.java: return a.getLanguage().equals(b.getLanguage())"
                    + " && a.getCountry().equals(b.getCountry());");
        allowed.add("MainActivity.java: Log.d(TAG, \"Lingver_Language: \" + Lingver.getInstance().getLanguage());");
        assertEquals(allowed, found);
        assertTrue(java("KqType.java").contains("return AppLanguages.code(AirUi.locale(context));"));
        assertTrue(java("WireWords.java").contains("final String code = AppLanguages.code(locale);"));
    }
}
