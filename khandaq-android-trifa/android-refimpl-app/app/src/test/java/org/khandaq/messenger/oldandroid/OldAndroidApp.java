package org.khandaq.messenger.oldandroid;

import android.content.res.Configuration;
import android.os.LocaleList;

import com.google.mlkit.common.sdkinternal.MlKitContext;
import com.yariksoffice.lingver.store.PreferenceLocaleStore;
import com.zoffcc.applications.trifa.MainApplication;

import java.util.Locale;

import androidx.work.WorkManager;

/**
 * KHANDAQ (21.12.2026): the app's own application, started as on a phone that speaks {@link #phone} and where a person
 * once chose the language {@link #chosen}, or none. Robolectric makes no content provider before it, so what those of
 * the libraries ready on a phone (androidx.startup, ML Kit) is readied here.
 */
public final class OldAndroidApp extends MainApplication
{
    /** For the next start: the languages of the phone, and the one chosen in Khandaq, null to follow the phone. */
    static String phone;
    static String chosen;
    static boolean ran;

    @Override
    public void onCreate()
    {
        ran = true;
        WorkManager.initialize(this, new androidx.work.Configuration.Builder().build());
        MlKitContext.initializeIfNeeded(this);

        final LocaleList languages = LocaleList.forLanguageTags(phone);
        LocaleList.setDefault(languages);
        final Configuration configuration = new Configuration(getResources().getConfiguration());
        configuration.setLocales(languages);
        getResources().updateConfiguration(configuration, getResources().getDisplayMetrics());
        if (chosen != null)
        {
            final PreferenceLocaleStore store = new PreferenceLocaleStore(this, Locale.ENGLISH);
            store.persistLocale(Locale.forLanguageTag(chosen));
            store.setFollowSystemLocale(false);
        }
        super.onCreate();
    }
}
