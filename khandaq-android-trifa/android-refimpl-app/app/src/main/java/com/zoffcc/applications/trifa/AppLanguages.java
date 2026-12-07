package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;

import java.util.Locale;

/**
 * KHANDAQ (task 25, batch 0): what the set of languages says of a locale's language (tools/site-i18n/languages.json
 * through the generated AppLanguageList): its place in the set and whether it is written right to left.
 */
final class AppLanguages
{
    private AppLanguages()
    {
    }

    /** The place of {@code locale}'s language in AppLanguageList.LANGUAGES, -1 for a language outside the set. */
    static int index(@Nullable final Locale locale)
    {
        if (locale == null)
        {
            return -1;
        }
        String language = locale.getLanguage();
        // java.util.Locale may keep the old ISO code of Indonesian.
        if ("in".equals(language))
        {
            language = "id";
        }
        for (int i = 0; i < AppLanguageList.LANGUAGES.length; i++)
        {
            if (AppLanguageList.LANGUAGES[i].equals(language))
            {
                return i;
            }
        }
        return -1;
    }

    /** Whether {@code locale}'s language is one of the set's right-to-left ones (ar, ur, fa, ps). */
    static boolean rightToLeft(@Nullable final Locale locale)
    {
        final int i = index(locale);
        return i >= 0 && AppLanguageList.RIGHT_TO_LEFT[i];
    }
}
