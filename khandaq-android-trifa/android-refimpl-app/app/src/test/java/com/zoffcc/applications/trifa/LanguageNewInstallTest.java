package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;

import com.yariksoffice.lingver.store.LocaleStore;
import com.yariksoffice.lingver.store.PreferenceLocaleStore;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.Locale;

import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 19C, SET-07): a new install follows the phone's language (Match system), so a later change of the
 * phone's language is followed; an install that ran before keeps its choice. Lingver's own store is used, as the app
 * uses it, so the key that tells the two apart is the library's.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class LanguageNewInstallTest
{
    private Context context;

    @Before
    public void setUp()
    {
        context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences(AppLocaleHelper.LINGVER_PREFERENCES, Context.MODE_PRIVATE).edit().clear().commit();
    }

    @Test
    public void a_new_install_follows_the_phone()
    {
        final LocaleStore store = AppLocaleHelper.startupStore(context, Locale.GERMAN);
        assertTrue(store.isFollowingSystemLocale());
    }

    @Test
    public void an_install_that_ran_with_a_language_keeps_it()
    {
        // What Lingver.init leaves at the first start of an older version: the language in effect, persisted.
        new PreferenceLocaleStore(context, Locale.ENGLISH).persistLocale(new Locale("ru"));

        final LocaleStore store = AppLocaleHelper.startupStore(context, Locale.ENGLISH);
        assertFalse(store.isFollowingSystemLocale());
        assertEquals("ru", store.getLocale().getLanguage());
    }

    @Test
    public void an_install_that_chose_match_system_keeps_following()
    {
        final PreferenceLocaleStore before = new PreferenceLocaleStore(context, Locale.ENGLISH);
        before.persistLocale(Locale.ENGLISH);
        before.setFollowSystemLocale(true);

        assertTrue(AppLocaleHelper.startupStore(context, Locale.ENGLISH).isFollowingSystemLocale());
    }

    @Test
    public void the_default_of_the_store_stays_the_phone_language_when_the_app_has_it()
    {
        final LocaleStore store = AppLocaleHelper.startupStore(context, new Locale("ar"));
        assertEquals("ar", store.getLocale().getLanguage());
    }

    @Test
    public void lingver_starts_with_this_store()
    {
        assertTrue(java("MainApplication.java").contains(
                "Lingver.init(this, AppLocaleHelper.startupStore(this, Locale.getDefault()));"));
    }
}
