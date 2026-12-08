package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.LocaleList;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.Locale;

import static com.zoffcc.applications.trifa.SettingsParitySource.body;
import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 25, batch 0; docs/APP-LANGUAGES.md 2.5): a number a translation formats itself (a %d, the count of a
 * plural) takes the decided digits as AppDigits does, so one screen never shows ۱۲ in one place and 12 in another.
 * The locale the app's resources format with carries the numbering system of its language ("ar-u-nu-arab",
 * "bn-u-nu-latn"), put in after Lingver sets the language, for the app and for every screen. Robolectric, for the
 * resources of a language.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class AppNumberingTest
{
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

    private static String formatted(final String tag)
    {
        final Configuration configuration = new Configuration(resources().getConfiguration());
        configuration.setLocales(new LocaleList(Locale.forLanguageTag(tag)));
        resources().updateConfiguration(configuration, resources().getDisplayMetrics());
        AppDigits.applyNumbering(resources());
        final Locale locale = resources().getConfiguration().getLocales().get(0);
        // What Resources.getString(id, args) and getQuantityString do with a %d.
        return String.format(locale, "%d", 12);
    }

    @Test
    public void a_count_a_translation_formats_takes_the_decided_digits()
    {
        assertEquals("١٢", formatted("ar-MA"));
        // The language and its region stay; the resources of the language are still chosen by them.
        assertEquals(new Locale("ar", "MA"), resources().getConfiguration().getLocales().get(0).stripExtensions());
        assertEquals("١٢", formatted("ar"));
        assertEquals("۱۲", formatted("fa"));
        assertEquals("۱۲", formatted("ps"));
        assertEquals("12", formatted("bn"));
        assertEquals("12", formatted("ur-IN"));
        assertEquals("12", formatted("en"));
        // The five of 09.12.2026: Punjabi in Shahmukhi as Android names it, Sindhi, Uyghur; Gurmukhi keeps its own.
        assertEquals("۱۲", formatted("pa-PK"));
        assertEquals("١٢", formatted("sd"));
        assertEquals("12", formatted("ug"));
        assertEquals("12", formatted("ku-TR"));
        assertEquals(new Locale("ar", "MA"), AppDigits.withNumbering(new Locale("ar", "MA")).stripExtensions());
        assertEquals("arab", AppDigits.withNumbering(Locale.forLanguageTag("ar-MA")).getUnicodeLocaleType("nu"));
        // A language outside the set keeps what it had.
        assertEquals(Locale.forLanguageTag("he"), AppDigits.withNumbering(Locale.forLanguageTag("he")));
    }

    @Test
    public void the_app_and_every_screen_take_it_after_the_language_is_set()
    {
        final String app = java("MainApplication.java");
        final String start = body(app, "public void onCreate()");
        assertTrue(start.indexOf("AppDigits.applyNumbering(getResources());")
                   > start.indexOf("AppLocaleHelper.syncAppCompatLocalesFromLingver();"));
        assertTrue(body(app, "public void onConfigurationChanged(@NonNull final Configuration newConfig)")
                           .contains("AppDigits.applyNumbering(getResources());"));
        assertTrue(body(java("AppLocaleHelper.java"),
                        "public void onActivityCreated(@NonNull final Activity activity, @Nullable final Bundle state)")
                           .contains("AppDigits.applyNumbering(activity.getResources());"));
        assertTrue(body(java("KqActivity.java"), "public void onConfigurationChanged(@NonNull final Configuration newConfig)")
                           .contains("AppDigits.applyNumbering(getResources());"));
    }
}
