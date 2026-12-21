package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.LocaleList;
import android.util.DisplayMetrics;

import com.yariksoffice.lingver.Lingver;
import com.yariksoffice.lingver.UpdateLocaleDelegate;
import com.yariksoffice.lingver.store.InMemoryLocaleStore;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import java.util.Locale;

import static org.junit.Assert.assertEquals;

/**
 * KHANDAQ (21.12.2026, the update from 0.2.101): the numbers of a language never cost a screen. Up to Android 11 a
 * LocaleList throws on a repeat, and the numbered locale put in front of a list that held it already did that in
 * Application's onActivityCreated: Khandaq with a fixed language did not open at all on Android 9, in each version from
 * 0.2.102 to 0.2.116, and one that follows the phone died as it came back after a change of the theme or the font.
 * Android 8.1, 10 and 11 of Robolectric; their LocaleList and ActivityThread are the platform's own.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {27, 29, 30}, application = Application.class)
public class AppNumberingRepeatTest
{
    private static final Locale RUSSIAN = new Locale("ru");
    private static final Locale ARABIC = new Locale("ar");

    private Locale defaultBefore;
    private LocaleList defaultsBefore;
    private Configuration configurationBefore;

    @Before
    public void setUp()
    {
        defaultBefore = Locale.getDefault();
        defaultsBefore = LocaleList.getDefault();
        configurationBefore = new Configuration(resources().getConfiguration());
    }

    @After
    public void tearDown()
    {
        LocaleList.setDefault(defaultsBefore);
        Locale.setDefault(defaultBefore);
        resources().updateConfiguration(configurationBefore, resources().getDisplayMetrics());
    }

    private static Resources resources()
    {
        return RuntimeEnvironment.getApplication().getResources();
    }

    private static Configuration speaking(final Resources resources, final String tags)
    {
        final Configuration configuration = new Configuration(resources.getConfiguration());
        configuration.setLocales(LocaleList.forLanguageTags(tags));
        return configuration;
    }

    private static String tags(final Resources resources)
    {
        return resources.getConfiguration().getLocales().toLanguageTags();
    }

    private static String numbered(final String tags)
    {
        resources().updateConfiguration(speaking(resources(), tags), resources().getDisplayMetrics());
        AppDigits.applyNumbering(resources());
        return tags(resources());
    }

    @Test
    public void each_locale_stands_once_with_the_numbered_one_in_front()
    {
        assertEquals("ar-u-nu-arab,en-US", numbered("ar,ar-u-nu-arab,en-US"));
        assertEquals("ru-u-nu-latn,ru-RU,en-US", numbered("ru,ru-u-nu-latn,ru-RU,en-US"));
        assertEquals("ru-u-nu-latn,ru-RU,en-US", numbered("ru,ru-RU,en-US,ru-u-nu-latn"));
        assertEquals("fa-u-nu-arabext,ru-RU", numbered("fa,fa-u-nu-arabext,ru-RU"));
    }

    @Test
    public void a_list_with_no_repeat_is_as_it_was()
    {
        assertEquals("ar-u-nu-arab", numbered("ar"));
        assertEquals("ru-u-nu-latn,en-US", numbered("ru,en-US"));
        assertEquals("en-US-u-nu-latn,ru-RU", numbered("en-US,ru-RU"));
        assertEquals("fa-u-nu-arabext,fa-IR,de-DE", numbered("fa,fa-IR,de-DE"));
        // Numbered already, and a language outside the set: nothing to do.
        assertEquals("ru-u-nu-latn,en-US", numbered("ru-u-nu-latn,en-US"));
        assertEquals("he", numbered("he"));
    }

    /** The app as MainApplication.onCreate makes it: Lingver with the language it holds, then the numbers. */
    private static void startApp(final Locale fixed, final String phone)
    {
        final Application app = RuntimeEnvironment.getApplication();
        LocaleList.setDefault(LocaleList.forLanguageTags(phone));
        resources().updateConfiguration(speaking(resources(), phone), resources().getDisplayMetrics());

        final InMemoryLocaleStore store = new InMemoryLocaleStore();
        store.setFollowSystemLocale(fixed == null);
        store.persistLocale(fixed == null ? Locale.getDefault() : fixed);
        final Lingver lingver = Lingver.Companion.createInstance$com_yariksoffice_lingver_library(
                store, new UpdateLocaleDelegate());
        lingver.setSystemLocale$com_yariksoffice_lingver_library(LocaleList.forLanguageTags(phone).get(0));
        lingver.initialize$com_yariksoffice_lingver_library(app);
        AppDigits.applyNumbering(resources());
        AppLocaleHelper.registerRedraw(app);
    }

    /** What ActivityThread does with the app's first locale at each configuration of the phone, its own code. */
    private static void systemTakesTheApp(final String phone)
    {
        final Object thread = RuntimeEnvironment.getActivityThread();
        ReflectionHelpers.callInstanceMethod(
                thread.getClass(), thread, "updateLocaleListFromAppContext",
                ReflectionHelpers.ClassParameter.from(Context.class, RuntimeEnvironment.getApplication()),
                ReflectionHelpers.ClassParameter.from(LocaleList.class, LocaleList.forLanguageTags(phone)));
    }

    /** The locales of a new screen after its onCreate: Lingver's callback set them, then ours the numbers. */
    private static String openedScreen()
    {
        return tags(Robolectric.buildActivity(Activity.class).create().get().getResources());
    }

    @Test
    public void a_fixed_language_opens_its_screens()
    {
        startApp(RUSSIAN, "ru-RU,en-US");
        for (int screen = 0; screen < 2; screen++)
        {
            systemTakesTheApp("ru-RU,en-US");
            assertEquals("ru-u-nu-latn,ru-RU,en-US", openedScreen());
        }
    }

    @Test
    public void a_fixed_language_the_phone_does_not_speak_opens_its_screens()
    {
        startApp(ARABIC, "en-US");
        for (int screen = 0; screen < 2; screen++)
        {
            systemTakesTheApp("en-US");
            assertEquals("ar-u-nu-arab,en-US", openedScreen());
        }
    }

    @Test
    public void the_phone_s_language_opens_its_screens()
    {
        startApp(null, "ru-RU,en-US");
        for (int screen = 0; screen < 2; screen++)
        {
            systemTakesTheApp("ru-RU,en-US");
            assertEquals("ru-RU-u-nu-latn,en-US", openedScreen());
        }
    }

    @Test
    public void whatever_goes_wrong_the_locales_stay_and_the_screen_opens()
    {
        final Resources refusing = new Resources(resources().getAssets(), resources().getDisplayMetrics(),
                                                 speaking(resources(), "ru,en-US"))
        {
            @Override
            public void updateConfiguration(final Configuration config, final DisplayMetrics metrics)
            {
                throw new IllegalArgumentException("list[1] is a repetition");
            }
        };
        AppDigits.applyNumbering(refusing);
        assertEquals("ru,en-US", tags(refusing));
    }
}
