package com.zoffcc.applications.trifa;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static com.zoffcc.applications.trifa.SettingsParitySource.JAVA;
import static com.zoffcc.applications.trifa.SettingsParitySource.body;
import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static com.zoffcc.applications.trifa.SettingsParitySource.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 25, batch 0; docs/APP-LANGUAGES.md 2.5): the digits of our words by the decided table, a fixed zero
 * per language, whatever the region and whatever the platform's CLDR data says: Arabic-Indic in Arabic and Sindhi,
 * Extended Arabic-Indic in Persian, Pashto and Punjabi in Shahmukhi, 0 to 9 in Bengali, Urdu, Hindi and the rest.
 */
public class AppDigitsTest
{
    private static final char ARAB = '٠';
    private static final char ARABEXT = '۰';

    @Test
    public void the_zero_of_each_language()
    {
        for (final String tag : new String[]{"ar", "ar-EG", "ar-SA", "ar-MA", "ar-DZ"})
        {
            assertEquals(tag, ARAB, AppDigits.zero(Locale.forLanguageTag(tag)));
        }
        for (final String tag : new String[]{"fa", "fa-IR", "fa-AF", "ps", "ps-AF"})
        {
            assertEquals(tag, ARABEXT, AppDigits.zero(Locale.forLanguageTag(tag)));
        }
        for (final String tag : new String[]{"bn", "bn-BD", "ur", "ur-IN", "hi", "ru", "en", "zh-CN", "ja", "de", "tr",
                                             "id", "ms", "am"})
        {
            assertEquals(tag, '0', AppDigits.zero(Locale.forLanguageTag(tag)));
        }
        assertEquals('0', AppDigits.zero(new Locale("in")));
        assertEquals('0', AppDigits.zero(Locale.forLanguageTag("xx")));
        assertEquals('0', AppDigits.zero(null));
        // The five of 09.12.2026: Sindhi Arabic-Indic, Punjabi in Shahmukhi (pa-PK on Android) Extended Arabic-Indic,
        // never Gurmukhi Punjabi, whose language is "pa" too.
        for (final String tag : new String[]{"sd", "sd-PK", "sd-Arab-PK"})
        {
            assertEquals(tag, ARAB, AppDigits.zero(Locale.forLanguageTag(tag)));
        }
        for (final String tag : new String[]{"pa-PK", "pa-Arab-PK", "pa-Arab", "pnb"})
        {
            assertEquals(tag, ARABEXT, AppDigits.zero(Locale.forLanguageTag(tag)));
        }
        for (final String tag : new String[]{"pa", "pa-IN", "pa-Guru-IN", "sd-Deva-IN", "ku", "ku-TR", "ug", "ug-CN",
                                             "yo", "yo-NG"})
        {
            assertEquals(tag, '0', AppDigits.zero(Locale.forLanguageTag(tag)));
        }
        // Every language of the set has its zero from digits.json, by the folder Android names it with.
        final JsonObject digits = JsonParser.parseString(read("../../../tools/app-languages/digits.json"))
                                            .getAsJsonObject();
        final JsonObject languages = digits.getAsJsonObject("languages");
        assertEquals(AppLanguageList.LANGUAGES.length, languages.size());
        for (int i = 0; i < AppLanguageList.LANGUAGES.length; i++)
        {
            final String code = AppLanguageList.LANGUAGES[i];
            final String system = languages.get(code).getAsString();
            final char expected = "arab".equals(system) ? ARAB : "arabext".equals(system) ? ARABEXT : '0';
            final Locale android = Locale.forLanguageTag(AppLocaleHelper.toLanguageTag(AppLanguageList.QUALIFIERS[i]));
            assertEquals(code, expected, AppDigits.zero(android));
        }
    }

    @Test
    public void numbers_come_out_in_those_digits_with_the_signs_of_the_locale()
    {
        assertEquals("1,234", AppDigits.integerFormat(Locale.ENGLISH).format(1234));
        assertEquals("١٢٣٤", digitsOf(AppDigits.integerFormat(Locale.forLanguageTag("ar-MA")).format(1234)));
        assertEquals("۱۲۳۴", digitsOf(AppDigits.integerFormat(Locale.forLanguageTag("fa")).format(1234)));
        assertEquals("1234", digitsOf(AppDigits.integerFormat(Locale.forLanguageTag("bn")).format(1234)));
        assertEquals("125", digitsOf(AppDigits.percentFormat(Locale.forLanguageTag("bn")).format(1.25)));
        assertEquals("۱۲۵", digitsOf(AppDigits.numberFormat(Locale.forLanguageTag("ps")).format(1.25)));
    }

    @Test
    public void every_number_of_the_app_takes_them()
    {
        final List<String> raw = new ArrayList<>();
        final File[] files = new File(new File("").getAbsoluteFile(), JAVA).listFiles((d, n) -> n.endsWith(".java"));
        assertTrue(files != null && files.length > 100);
        for (final File f : files)
        {
            final String code = AntispamOnRequestTest.code(read(JAVA + f.getName()));
            if (!f.getName().equals("AppDigits.java")
                && (code.contains("NumberFormat.get") || code.contains("DecimalFormatSymbols.getInstance(")))
            {
                raw.add(f.getName());
            }
        }
        assertEquals("formats of the platform's digits: " + raw, 0, raw.size());
        assertTrue(body(java("AirUi.java"), "static String localDigits(final Context context, final String text)")
                           .contains("AppDigits.zero(locale(context))"));
    }

    /** The decimal digits of a formatted number, its signs left out. */
    private static String digitsOf(final String text)
    {
        final StringBuilder out = new StringBuilder();
        for (int i = 0; i < text.length(); i++)
        {
            if (Character.getType(text.charAt(i)) == Character.DECIMAL_DIGIT_NUMBER)
            {
                out.append(text.charAt(i));
            }
        }
        return out.toString();
    }
}
