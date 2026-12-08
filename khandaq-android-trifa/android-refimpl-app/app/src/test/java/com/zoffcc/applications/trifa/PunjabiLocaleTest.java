package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.icu.util.ULocale;
import android.os.LocaleList;
import android.text.TextUtils;
import android.text.format.DateFormat;
import android.view.View;

import com.google.gson.JsonParser;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (docs/APP-LANGUAGES.md 9, "Punjabi's codes", 09.12.2026): Android names Punjabi in Shahmukhi, pnb in the set,
 * by the locale pa-PK, whose getLanguage() is "pa", the language of Gurmukhi too. Its numbers, dates and direction
 * must be those of Shahmukhi: the locale the app formats with after Lingver set it (AppDigits.applyNumbering) writes
 * Shahmukhi months and Extended Arabic-Indic digits, right to left, while a Gurmukhi phone (pa, pa-IN) reads as no
 * language of the set. The interface language of the cascade is the set's code. Robolectric: java.text is the JDK's,
 * android.icu the data of Android 14.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class PunjabiLocaleTest
{
    private static final String ROOT = "../../../";
    /** CLDR's March in Shahmukhi (pa_Arab), and in Gurmukhi, English and Russian. */
    private static final String MARCH = "مارچ";
    private static final String[] NOT_MARCH = {"ਮਾਰਚ", "March", "Mar", "мар"};

    private Locale defaultBefore;
    private Configuration configurationBefore;

    @Before
    public void setUp()
    {
        defaultBefore = Locale.getDefault();
        configurationBefore = new Configuration(resources().getConfiguration());
    }

    @After
    public void tearDown()
    {
        Locale.setDefault(defaultBefore);
        resources().updateConfiguration(configurationBefore, resources().getDisplayMetrics());
    }

    private static Resources resources()
    {
        return RuntimeEnvironment.getApplication().getResources();
    }

    /** The locale the app's resources and dates format with once Lingver set {@code locale}, as the app does. */
    private static Locale formattingLocale(final Locale locale)
    {
        Locale.setDefault(locale);
        final Configuration configuration = new Configuration(resources().getConfiguration());
        configuration.setLocales(new LocaleList(locale));
        resources().updateConfiguration(configuration, resources().getDisplayMetrics());
        AppDigits.applyNumbering(resources());
        return resources().getConfiguration().getLocales().get(0);
    }

    private static Date march15()
    {
        final Calendar calendar = Calendar.getInstance(TimeZone.getTimeZone("UTC"), Locale.ROOT);
        calendar.clear();
        calendar.set(2026, Calendar.MARCH, 15, 12, 0, 0);
        return calendar.getTime();
    }

    /** A day as AirTranscript and AirChatPanel write it: the platform's pattern for the skeleton, in the locale. */
    private static String day(final Locale locale)
    {
        final String pattern = DateFormat.getBestDateTimePattern(locale, "dMMMMy");
        final SimpleDateFormat format = new SimpleDateFormat(pattern, locale);
        format.setTimeZone(TimeZone.getTimeZone("UTC"));
        return format.format(march15());
    }

    private static void assertShahmukhi(final String what, final String text)
    {
        assertTrue(what + ": " + text, text.contains(MARCH));
        for (final String other : NOT_MARCH)
        {
            assertFalse(what + ": " + text, text.contains(other));
        }
        assertTrue(what + ": " + text, text.contains("۱۵") && text.contains("۲۰۲۶"));
    }

    @Test
    public void the_locale_of_punjabi_formats_shahmukhi_with_its_digits()
    {
        final Locale held = AppLocaleHelper.localeForCode("pa-rPK");
        assertEquals(new Locale("pa", "PK"), held);
        assertEquals("pa", held.getLanguage());
        final Locale locale = formattingLocale(held);
        // Dates as Android's own ICU data has them, and as the app writes them (java.text: the JDK's data here).
        final android.icu.text.SimpleDateFormat icu =
                new android.icu.text.SimpleDateFormat("d MMMM y", ULocale.forLocale(locale));
        icu.setTimeZone(android.icu.util.TimeZone.getTimeZone("UTC"));
        assertShahmukhi("android.icu", icu.format(march15()));
        assertShahmukhi("java.text", day(locale));
        assertEquals("pa-Arab-PK-u-nu-arabext", locale.toLanguageTag());
        assertEquals("the default locale follows", locale, Locale.getDefault());
        // Numbers: a translation's %d, the app's own formats, the ten digits.
        assertEquals("۱۲", String.format(locale, "%d", 12));
        assertEquals("۱۲۳۴۵۶۷۸۹۰", digitsOf(AppDigits.integerFormat(locale).format(1234567890L)));
        assertEquals('۰', AppDigits.zero(held));
        assertEquals('۰', AppDigits.zero(locale));
        // Right to left: the set's direction, the layout the platform takes from the locale, the configuration's.
        assertTrue(AppLanguages.rightToLeft(held));
        assertEquals(View.LAYOUT_DIRECTION_RTL, TextUtils.getLayoutDirectionFromLocale(held));
        assertEquals(View.LAYOUT_DIRECTION_RTL, TextUtils.getLayoutDirectionFromLocale(locale));
        assertEquals(View.LAYOUT_DIRECTION_RTL, resources().getConfiguration().getLayoutDirection());
    }

    @Test
    public void the_script_is_that_of_the_ios_name_of_the_language() throws Exception
    {
        // iOS names pnb pa-Arab (system_language_vectors.json "codes"): the same script on Android.
        final String ios = JsonParser.parseString(new String(Files.readAllBytes(
                new File(ROOT + "tools/app-languages/system_language_vectors.json").toPath()), StandardCharsets.UTF_8))
                                     .getAsJsonObject().getAsJsonObject("codes").getAsJsonObject("ios")
                                     .get("pnb").getAsString();
        assertEquals(Locale.forLanguageTag(ios).getScript(),
                     AppDigits.withNumbering(AppLocaleHelper.localeForCode("pa-rPK")).getScript());
        // No other language of the set takes a script it does not have.
        for (int i = 0; i < AppLanguageList.LANGUAGES.length; i++)
        {
            if (!"pnb".equals(AppLanguageList.LANGUAGES[i]))
            {
                final Locale own = AppLocaleHelper.localeForCode(AppLanguageList.QUALIFIERS[i]);
                assertEquals(AppLanguageList.LANGUAGES[i], own.getScript(), AppDigits.withNumbering(own).getScript());
            }
        }
    }

    @Test
    public void a_gurmukhi_phone_keeps_its_own_locale()
    {
        for (final String tag : new String[]{"pa", "pa-IN", "pa-Guru-IN"})
        {
            final Locale gurmukhi = Locale.forLanguageTag(tag);
            assertEquals(tag, gurmukhi, AppDigits.withNumbering(gurmukhi));
            assertEquals(tag, '0', AppDigits.zero(gurmukhi));
            assertFalse(tag, AppLanguages.rightToLeft(gurmukhi));
            assertEquals(tag, View.LAYOUT_DIRECTION_LTR, TextUtils.getLayoutDirectionFromLocale(gurmukhi));
            assertEquals(tag, gurmukhi, formattingLocale(gurmukhi));
        }
    }

    @Test
    public void the_cascade_asks_the_interface_language_by_the_set_s_code()
    {
        assertEquals("pnb", KqType.language(in("pa-PK")));
        assertTrue(KqType.arabicFirst(in("pa-PK")));
        assertTrue(KqType.arabicFirst(in("pa-Arab-PK")));
        assertFalse(KqType.arabicFirst(in("pa-IN")));
        assertNull(KqType.language(in("pa-IN")));
        assertTrue(KqType.arabicFirst(in("sd")));
        assertTrue(KqType.arabicFirst(in("ug-CN")));
        assertFalse(KqType.arabicFirst(in("ku-TR")));
        assertFalse(KqType.arabicFirst(in("yo")));
        assertEquals(KqFontCascade.chain(KqFontCascade.Arabic.PLEX, "pnb"), KqType.chain(in("pa-PK")));
        // Our own words in a Sindhi interface take Naskh; names and quotes keep Plex.
        assertEquals(KqFontCascade.chain(KqFontCascade.Arabic.NASKH, "sd"), KqType.ownChain(in("sd")));
        assertEquals(KqFontCascade.Face.NASKH, KqType.ownChain(in("sd-PK")).get(0));
        assertEquals(KqFontCascade.Face.ARABIC, KqType.chain(in("sd")).get(0));
        for (final String tag : new String[]{"ur", "pa-PK", "ug", "ar", "fa", "en", "ru", "sd-Deva-IN"})
        {
            assertEquals(tag, KqType.chain(in(tag)), KqType.ownChain(in(tag)));
        }
    }

    private static Context in(final String tag)
    {
        final Context app = RuntimeEnvironment.getApplication();
        final Configuration configuration = new Configuration(app.getResources().getConfiguration());
        configuration.setLocale(Locale.forLanguageTag(tag));
        return app.createConfigurationContext(configuration);
    }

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
