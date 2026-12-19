package com.zoffcc.applications.trifa;

import android.app.Application;
import android.os.Build;

import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.os.LocaleListCompat;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox 9639, 19.12.2026): on Android 12 and earlier AppCompat is never told the app's languages. It kept them
 * itself there and, at every onStart, made a screen again whose configuration named other ones: Lingver sets the
 * language on each screen and AppDigits adds the numbering to its first locale (en-US-u-nu-latn), so they never
 * matched and every screen was made again without end, from the first start (Android 11 tester, AVD API 30: 150
 * remakes in 8 s). From Android 13 AppCompat hands them to the system (LocaleManager), the language of Khandaq in the
 * phone's settings, and is told as before.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, application = Application.class)
public class AppCompatLocalesTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void android_11_keeps_appcompat_out_of_the_app_s_languages()
    {
        AppLocaleHelper.setAppCompatLocales(LocaleListCompat.forLanguageTags("ru"));
        assertTrue(AppCompatDelegate.getApplicationLocales().isEmpty());
        AppLocaleHelper.setAppCompatLocales(LocaleListCompat.forLanguageTags("ar"));
        assertTrue(AppCompatDelegate.getApplicationLocales().isEmpty());
    }

    @Test
    public void the_system_keeps_them_from_android_13()
    {
        assertTrue(AppLocaleHelper.appCompatKeepsLocales(Build.VERSION_CODES.O));
        assertTrue(AppLocaleHelper.appCompatKeepsLocales(Build.VERSION_CODES.P));
        assertTrue(AppLocaleHelper.appCompatKeepsLocales(Build.VERSION_CODES.R));
        assertTrue(AppLocaleHelper.appCompatKeepsLocales(Build.VERSION_CODES.S_V2));
        assertFalse(AppLocaleHelper.appCompatKeepsLocales(Build.VERSION_CODES.TIRAMISU));
        assertFalse(AppLocaleHelper.appCompatKeepsLocales(Build.VERSION_CODES.VANILLA_ICE_CREAM));
    }

    @Test
    public void every_call_goes_through_the_one_helper()
    {
        final String helper = ChatPinsTest.read(JAVA + "AppLocaleHelper.java");
        // The helper's own call is the only one left in the app.
        assertEquals(2, helper.split("AppCompatDelegate\\.setApplicationLocales\\(", -1).length);
        final String own = ChatPinsTest.bare(ChatPinsTest.body(helper, "static void setAppCompatLocales("));
        ChatPinsTest.assertInOrder(own, "if(appCompatKeepsLocales(Build.VERSION.SDK_INT)){return;}",
                                   "AppCompatDelegate.setApplicationLocales(locales);");
        for (final String file : new java.io.File(JAVA).list())
        {
            if (file.endsWith(".java") && !file.equals("AppLocaleHelper.java"))
            {
                assertFalse(file, ChatPinsTest.read(JAVA + file).contains("AppCompatDelegate.setApplicationLocales("));
            }
        }
    }
}
