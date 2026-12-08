package com.zoffcc.applications.trifa;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Locale;

/**
 * KHANDAQ (task 25, batch 0): what the set of languages says of a locale's language (tools/site-i18n/languages.json
 * through the generated AppLanguageList): its place in the set and whether it is written right to left.
 *
 * A locale names a language of the set by the rule of docs/APP-LANGUAGES.md 2.1 (09.12.2026), not by its first
 * subtag: its tag is the language's code or one of its tags (AppLanguageList.SYSTEM_TAGS), whole or followed by more
 * subtags, and none of its not_tags (NOT_SYSTEM_TAGS); case and "_" or "-" do not matter. So Punjabi in Shahmukhi,
 * which Android keeps as pa-PK, is the set's pnb, while pa and pa-IN (Gurmukhi) are no language of the set, and
 * ku-Arab (Central Kurdish) is not the set's Kurmanji. The reference is gen_language_lists.system_language; the cases
 * are tools/app-languages/system_language_vectors.json (SystemLanguageVectorsTest).
 */
final class AppLanguages
{
    /**
     * The script the platform's formats need for a language Android names by its region (docs/APP-LANGUAGES.md 9):
     * Punjabi in Shahmukhi is pa-PK here, as Lingver stores no script, and the JDK's data read pa-PK as Gurmukhi.
     */
    private static final String[][] FORMAT_SCRIPTS = {{"pnb", "Arab"}};

    /** The last locale asked and its place: the views of a screen ask for the same locale on every bind. */
    private static volatile Asked last = null;

    private static final class Asked
    {
        final Locale locale;
        final int index;

        Asked(final Locale locale, final int index)
        {
            this.locale = locale;
            this.index = index;
        }
    }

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
        final Asked known = last;
        if (known != null && known.locale.equals(locale))
        {
            return known.index;
        }
        final int i = index(locale.toLanguageTag());
        last = new Asked(locale, i);
        return i;
    }

    /** The place in AppLanguageList.LANGUAGES of the language a tag of the phone names, -1 for none. */
    static int index(@Nullable final String tag)
    {
        if (tag == null)
        {
            return -1;
        }
        final String normal = normal(tag);
        for (int i = 0; i < AppLanguageList.LANGUAGES.length; i++)
        {
            if (names(normal, i))
            {
                return i;
            }
        }
        return -1;
    }

    /** The set's code of {@code locale}'s language ("pnb" for pa-PK), null for a language outside the set. */
    @Nullable
    static String code(@Nullable final Locale locale)
    {
        final int i = index(locale);
        return i < 0 ? null : AppLanguageList.LANGUAGES[i];
    }

    /** Whether {@code locale}'s language is one of the set's right-to-left ones (languages.json "dir"). */
    static boolean rightToLeft(@Nullable final Locale locale)
    {
        final int i = index(locale);
        return i >= 0 && AppLanguageList.RIGHT_TO_LEFT[i];
    }

    /** The script the platform's dates and numbers need for the language at {@code index}, "" for its locale's own. */
    @NonNull
    static String formatScript(final int index)
    {
        if (index >= 0 && index < AppLanguageList.LANGUAGES.length)
        {
            for (final String[] entry : FORMAT_SCRIPTS)
            {
                if (entry[0].equals(AppLanguageList.LANGUAGES[index]))
                {
                    return entry[1];
                }
            }
        }
        return "";
    }

    /**
     * The language the app shows when it follows the phone: the first of the phone's tags, in their order, that
     * names a language of {@code offered} (resource folder codes, as AppLanguageList.OFFERED), that folder code;
     * English when none does.
     */
    @NonNull
    static String systemLanguage(@NonNull final Iterable<String> tags, @NonNull final String[] offered)
    {
        for (final String tag : tags)
        {
            if (tag == null)
            {
                continue;
            }
            final String normal = normal(tag);
            for (final String folder : offered)
            {
                final int i = indexOfFolder(folder);
                if (i >= 0 && names(normal, i))
                {
                    return folder;
                }
            }
        }
        return AppLocaleHelper.ENGLISH;
    }

    /** The place of a resource folder code ("pa-rPK", "in") in AppLanguageList.QUALIFIERS, -1 for none. */
    static int indexOfFolder(@Nullable final String folder)
    {
        for (int i = 0; i < AppLanguageList.QUALIFIERS.length; i++)
        {
            if (AppLanguageList.QUALIFIERS[i].equals(folder))
            {
                return i;
            }
        }
        return -1;
    }

    /**
     * A tag as SYSTEM_TAGS hold them: lowercase with "-". java.util.Locale may keep "in", the old ISO code of
     * Indonesian, which the set names "id".
     */
    static String normal(@NonNull final String tag)
    {
        final String normal = tag.trim().replace('_', '-').toLowerCase(Locale.ROOT);
        return normal.equals("in") || normal.startsWith("in-") ? "id" + normal.substring(2) : normal;
    }

    /** Whether {@code tag} is {@code prefix}, or {@code prefix} and more subtags: pa-arab-pk begins pa-arab. */
    static boolean begins(@NonNull final String tag, @NonNull final String prefix)
    {
        return tag.equals(prefix) || tag.startsWith(prefix + "-");
    }

    /** Whether a tag as {@link #normal} writes it names the language at {@code index}. */
    static boolean names(@NonNull final String normal, final int index)
    {
        boolean named = false;
        for (final String prefix : AppLanguageList.SYSTEM_TAGS[index])
        {
            if (begins(normal, prefix))
            {
                named = true;
                break;
            }
        }
        if (!named)
        {
            return false;
        }
        for (final String prefix : AppLanguageList.NOT_SYSTEM_TAGS[index])
        {
            if (begins(normal, prefix))
            {
                return false;
            }
        }
        return true;
    }
}
