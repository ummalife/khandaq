package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.app.LocaleManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.os.LocaleList;
import android.util.Log;

import com.yariksoffice.lingver.Lingver;
import com.yariksoffice.lingver.store.LocaleStore;
import com.yariksoffice.lingver.store.PreferenceLocaleStore;

import java.util.Arrays;
import java.util.Collections;
import java.util.Locale;
import java.util.Set;
import java.util.WeakHashMap;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.os.LocaleListCompat;
import androidx.preference.PreferenceManager;

/**
 * Applies user-selected app locale and restarts the UI so cached strings (e.g. drawer) refresh.
 */
public final class AppLocaleHelper
{
    private static final String TAG = "trifa.AppLocaleHelper";

    /**
     * KHANDAQ (#248, task 25): the languages Android offers, as their resource folders name them (zh-rCN, in), in the
     * order of the picker: tools/app-languages/offered.json through the generated AppLanguageList, the list the APK's
     * resConfigs (languages.gradle) and the phone's per-app language (locales_config.xml) come from too. A language is
     * listed there only once the checker finds it whole (docs/APP-LANGUAGES.md, 5, the gate).
     */
    public static final String[] SUPPORTED_LANG_CODES = AppLanguageList.OFFERED.clone();
    /** The code applyLocaleAndRestart takes for following the phone's language. */
    static final String FOLLOW_SYSTEM = "_default_";
    /**
     * KHANDAQ (task 19C, SET-07): the choices of Settings, Language, in their order: Match system first, as on iOS
     * and the desktop, then the languages offered. Once a language was picked there was no way back to the phone's.
     */
    static final String[] CHOICE_CODES = choiceCodes();
    /** The language the app shows when the phone's is not offered, and the choice that stands for a code it is not. */
    static final String ENGLISH = "en";

    private static String[] choiceCodes()
    {
        final String[] codes = new String[SUPPORTED_LANG_CODES.length + 1];
        codes[0] = FOLLOW_SYSTEM;
        System.arraycopy(SUPPORTED_LANG_CODES, 0, codes, 1, SUPPORTED_LANG_CODES.length);
        return codes;
    }

    /** The names of the choices: {@code matchSystem} in the app's words, then each language in its own. */
    static String[] choiceNames(final String matchSystem)
    {
        final String[] names = new String[AppLanguageList.OFFERED_NATIVE_NAMES.length + 1];
        names[0] = matchSystem;
        System.arraycopy(AppLanguageList.OFFERED_NATIVE_NAMES, 0, names, 1, AppLanguageList.OFFERED_NATIVE_NAMES.length);
        return names;
    }

    /** The choice that stands for the language in effect: Match system while the app follows the phone. */
    static int choiceIndex(final boolean followingSystem, final String langCode)
    {
        if (followingSystem)
        {
            return 0;
        }
        int english = 1;
        for (int i = 1; i < CHOICE_CODES.length; i++)
        {
            if (CHOICE_CODES[i].equals(langCode))
            {
                return i;
            }
            if (CHOICE_CODES[i].equals(ENGLISH))
            {
                english = i;
            }
        }
        // A code the picker does not offer reads as English, the language the app then shows.
        return english;
    }

    /** Lingver's own store (PreferenceLocaleStore of Lingver 1.3.0): its file, and the key of a language it holds. */
    static final String LINGVER_PREFERENCES = "lingver_preference";
    static final String LINGVER_LANGUAGE_KEY = "language_key";

    /**
     * KHANDAQ (task 19C, SET-07): the store Lingver starts with. A new install follows the phone's language (Match
     * system), so a later change of that language is followed too; it used to fix the phone's language of the first
     * start. Lingver keeps the language in effect from its first start on, so a store that holds one is an install
     * that ran before, and it keeps its choice: a language, or Match system. Before Lingver.init.
     */
    static LocaleStore startupStore(@NonNull final Context context, final Locale systemLocale)
    {
        final boolean ranBefore = context.getSharedPreferences(LINGVER_PREFERENCES, Context.MODE_PRIVATE)
                                         .contains(LINGVER_LANGUAGE_KEY);
        final PreferenceLocaleStore store = new PreferenceLocaleStore(context, startupLocaleFor(systemLocale));
        if (!ranBefore)
        {
            store.setFollowSystemLocale(true);
        }
        return store;
    }

    /** Whether the app follows the phone's language (Lingver), false before Lingver is up. */
    static boolean followsSystem()
    {
        try
        {
            return Lingver.getInstance().isFollowingSystemLocale();
        }
        catch (Exception e)
        {
            return false;
        }
    }

    private AppLocaleHelper()
    {
    }

    /** KHANDAQ (#248): the locale a fresh install should start in — the phone's language when we speak
     *  it, English otherwise. Without this, an unsupported system language (say German) left the app
     *  believing it was German: strings fell back to English anyway, but the picker and the per-app
     *  language setting disagreed with what the user actually saw. */
    public static Locale startupLocaleFor(final Locale systemLocale)
    {
        return systemLocale == null ? Locale.ENGLISH : startupLocaleForTags(new String[]{systemLocale.toLanguageTag()});
    }

    /**
     * KHANDAQ (docs/APP-LANGUAGES.md 2.1): the locale of the first of the phone's tags, in their order, that names a
     * language offered (AppLanguages.systemLanguage), English when none does. A Gurmukhi Punjabi phone (pa, pa-IN)
     * is not the Shahmukhi of the set, nor a Central Kurdish one (ku-Arab) its Kurmanji; any Chinese is the
     * Simplified the app is written in.
     */
    static Locale startupLocaleForTags(final String[] tags)
    {
        try
        {
            return localeForCode(AppLanguages.systemLanguage(Arrays.asList(tags), SUPPORTED_LANG_CODES));
        }
        catch (Exception e)
        {
            Log.i(TAG, "startupLocaleForTags:EE:" + e.getMessage());
        }
        return Locale.ENGLISH;
    }

    /** The code (a folder code of SUPPORTED_LANG_CODES) currently in effect, for showing in the settings row. */
    public static String currentLangCode()
    {
        try
        {
            final String tag = Lingver.getInstance().getLocale().toLanguageTag();
            return AppLanguages.systemLanguage(Collections.singletonList(tag), SUPPORTED_LANG_CODES);
        }
        catch (Exception ignored)
        {
        }
        return ENGLISH;
    }

    /** Persist locale, sync AppCompat per-app language API, then restart to MainActivity. */
    public static void applyLocaleAndRestart(final Activity activity, final String langCode)
    {
        applyLocaleAndRestart(activity, langCode, false);
    }

    /**
     * KHANDAQ (redesign, E18): as above; with reopenSettings the app comes back on Settings, so the
     * screen the language was changed on is the one that shows it at once.
     */
    public static void applyLocaleAndRestart(final Activity activity, final String langCode, final boolean reopenSettings)
    {
        if (langCode == null || langCode.isEmpty())
        {
            return;
        }

        final String code = langCode.trim();
        Log.i(TAG, "applyLocaleAndRestart:" + code);

        if ("_default_".equals(code))
        {
            if (Lingver.getInstance().isFollowingSystemLocale())
            {
                return;
            }
            applyFollowSystem(activity);
        }
        else
        {
            final Locale target = localeForCode(code);
            if (!Lingver.getInstance().isFollowingSystemLocale() && localesMatch(Lingver.getInstance().getLocale(), target))
            {
                return;
            }
            applyFixedLocale(activity, target, code);
        }

        restartToMain(activity, reopenSettings);
    }

    /**
     * Set while the phone holds a language for Khandaq itself (per-app language), from its settings or from
     * the picker here, so that "System default" chosen there later can be told from a phone that never
     * held one.
     */
    private static final String PREF_APP_LOCALES_SEEN = "kq_app_locales_seen";

    /** The screens alive now, and those the language moved under: each of these is drawn again as it comes back. */
    private static final Set<Activity> openScreens = Collections.newSetFromMap(new WeakHashMap<>());
    private static final Set<Activity> staleScreens = Collections.newSetFromMap(new WeakHashMap<>());

    /**
     * KHANDAQ (redesign stage 5): from Android 13 the phone's settings set the language of Khandaq itself
     * (res/xml/locales_config.xml), and the picker here writes that same setting. Lingver kept its own
     * stored choice over a change made in the phone's settings: at the next start, and at once on every
     * configuration change, so the phone named one language and Khandaq showed another. The phone's choice
     * is taken into Lingver here, as the picker would take it: its language when one is set, and the
     * phone's own language when "System default" is set after a language had been. A phone that never held
     * one for Khandaq leaves Lingver as it is (#248). Main thread; true when Lingver's language moved.
     */
    static boolean adoptPhoneAppLanguage(@NonNull final Context context)
    {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU)
        {
            return false;
        }
        try
        {
            final LocaleManager manager = context.getSystemService(LocaleManager.class);
            if (manager == null)
            {
                return false;
            }
            final LocaleList chosen = manager.getApplicationLocales();
            final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
            final boolean seen = prefs.getBoolean(PREF_APP_LOCALES_SEEN, false);
            final Lingver lingver = Lingver.getInstance();
            final Locale before = lingver.getLocale();
            if (chosen.isEmpty())
            {
                if (!seen)
                {
                    return false;
                }
                prefs.edit().remove(PREF_APP_LOCALES_SEEN).apply();
                if (lingver.isFollowingSystemLocale())
                {
                    return false;
                }
                Log.i(TAG, "adoptPhoneAppLanguage: system default");
                lingver.setFollowSystemLocale(context);
                return !localesMatch(before, lingver.getLocale());
            }
            if (!seen)
            {
                prefs.edit().putBoolean(PREF_APP_LOCALES_SEEN, true).apply();
            }
            final Locale locale = startupLocaleForTags(chosen.toLanguageTags().split(","));
            final boolean same = localesMatch(before, locale);
            if (same && !lingver.isFollowingSystemLocale())
            {
                return false;
            }
            Log.i(TAG, "adoptPhoneAppLanguage: " + locale.toLanguageTag());
            lingver.setLocale(context, locale);
            return !same;
        }
        catch (Exception e)
        {
            Log.i(TAG, "adoptPhoneAppLanguage:EE:" + e.getMessage());
            return false;
        }
    }

    /** Lingver's language now, or null before Lingver is up. */
    @Nullable
    static Locale lingverLocaleOrNull()
    {
        try
        {
            return Lingver.getInstance().getLocale();
        }
        catch (Exception e)
        {
            return null;
        }
    }

    /**
     * After a configuration change: when Lingver's language is no longer {@code before}, the screens open
     * now are drawn again in it as each comes back (they handle "locale" themselves, so nothing else
     * redraws them). A screen the system relaunches anyway, as for a change of writing direction, comes
     * back as a new one and is not drawn twice; one left in front (split screen) waits for its next return.
     */
    static void redrawIfLanguageMoved(@Nullable final Locale before)
    {
        final Locale after = lingverLocaleOrNull();
        if (before == null || after == null || localesMatch(before, after))
        {
            return;
        }
        Log.i(TAG, "redrawIfLanguageMoved: " + before.toLanguageTag() + " to " + after.toLanguageTag());
        staleScreens.addAll(openScreens);
    }

    /** A call keeps its screen; it takes the language with the next one. */
    private static boolean redrawable(@NonNull final Activity activity)
    {
        return !activity.isFinishing() && !(activity instanceof CallingActivity)
               && !(activity instanceof CallingWaitingActivity);
    }

    /** Follows the screens for {@link #redrawIfLanguageMoved}; once, from Application.onCreate. */
    static void registerRedraw(@NonNull final Application application)
    {
        application.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks()
        {
            @Override
            public void onActivityCreated(@NonNull final Activity activity, @Nullable final Bundle state)
            {
                openScreens.add(activity);
                // KHANDAQ (task 25): after Lingver's own callback set the screen's language, its numbers take the
                // decided digits (AppDigits.applyNumbering).
                AppDigits.applyNumbering(activity.getResources());
            }

            @Override
            public void onActivityStarted(@NonNull final Activity activity)
            {
            }

            @Override
            public void onActivityResumed(@NonNull final Activity activity)
            {
                if (staleScreens.remove(activity) && redrawable(activity))
                {
                    activity.recreate();
                }
            }

            @Override
            public void onActivityPaused(@NonNull final Activity activity)
            {
            }

            @Override
            public void onActivityStopped(@NonNull final Activity activity)
            {
            }

            @Override
            public void onActivitySaveInstanceState(@NonNull final Activity activity, @NonNull final Bundle state)
            {
            }

            @Override
            public void onActivityDestroyed(@NonNull final Activity activity)
            {
                openScreens.remove(activity);
                staleScreens.remove(activity);
            }
        });
    }

    /** Keep AppCompat per-app locale in sync with Lingver after process start. */
    public static void syncAppCompatLocalesFromLingver()
    {
        if (Lingver.getInstance().isFollowingSystemLocale())
        {
            setAppCompatLocales(LocaleListCompat.getEmptyLocaleList());
        }
        else
        {
            final Locale locale = Lingver.getInstance().getLocale();
            setAppCompatLocales(LocaleListCompat.create(locale));
        }
    }

    /**
     * KHANDAQ (inbox 9639, 19.12.2026): AppCompat's per-app language, told from Android 13 on only, where it is the
     * system's own (LocaleManager, the language of Khandaq in the phone's settings). Below that AppCompat keeps the
     * languages itself and, at every onStart, makes a screen again whose configuration names other languages than
     * those it keeps. Lingver sets the language on each screen, and AppDigits puts the numbering of the language into
     * the screen's first locale (en-US-u-nu-latn), so the two never matched: on Android 12 and earlier every screen
     * was made again, without end, from the first start (the screen flickered and took no touch). Lingver alone sets
     * the language there, as it did before these calls.
     */
    static void setAppCompatLocales(@NonNull final LocaleListCompat locales)
    {
        if (appCompatKeepsLocales(Build.VERSION.SDK_INT))
        {
            return;
        }
        AppCompatDelegate.setApplicationLocales(locales);
    }

    /** Whether AppCompat would keep the app's languages itself on this Android (12 and earlier), not the system. */
    static boolean appCompatKeepsLocales(final int sdk)
    {
        return sdk < Build.VERSION_CODES.TIRAMISU;
    }

    /**
     * The BCP 47 tag of a resource folder code: "zh-rCN" is zh-CN, "pt-rBR" pt-BR, and "in", the folder Android keeps
     * Indonesian in (docs/APP-LANGUAGES.md 8.1), id.
     */
    public static String toLanguageTag(final String langCode)
    {
        if ("in".equals(langCode))
        {
            return "id";
        }
        final int region = langCode.indexOf("-r");
        return region > 0 ? langCode.substring(0, region) + "-" + langCode.substring(region + 2) : langCode;
    }

    public static Locale localeForCode(final String langCode)
    {
        switch (langCode)
        {
            case "en":
                return Locale.ENGLISH;
            case "zh-rCN":
                return Locale.SIMPLIFIED_CHINESE;
            default:
                return localeFromTag(toLanguageTag(langCode));
        }
    }

    private static void applyFollowSystem(final Context context)
    {
        setAppCompatLocales(LocaleListCompat.getEmptyLocaleList());
        Lingver.getInstance().setFollowSystemLocale(context);
    }

    private static void applyFixedLocale(final Context context, final Locale locale, final String langCode)
    {
        setAppCompatLocales(LocaleListCompat.forLanguageTags(toLanguageTag(langCode)));
        Lingver.getInstance().setLocale(context, locale);
    }

    private static Locale localeFromTag(final String tag)
    {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP)
        {
            return Locale.forLanguageTag(tag);
        }
        final String[] parts = tag.split("-", 2);
        if (parts.length >= 2)
        {
            return new Locale(parts[0], parts[1]);
        }
        return new Locale(parts[0]);
    }

    private static boolean localesMatch(final Locale a, final Locale b)
    {
        return a.getLanguage().equals(b.getLanguage()) && a.getCountry().equals(b.getCountry());
    }

    static void restartToMain(final Activity activity)
    {
        restartToMain(activity, false);
    }

    static void restartToMain(final Activity activity, final boolean reopenSettings)
    {
        final Intent intent = new Intent(activity, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        if (reopenSettings)
        {
            intent.putExtra(MainActivity.EXTRA_OPEN_SETTINGS, true);
        }
        activity.startActivity(intent);
        activity.finishAffinity();
    }
}
