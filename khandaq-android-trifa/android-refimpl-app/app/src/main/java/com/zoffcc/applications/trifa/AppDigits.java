package com.zoffcc.applications.trifa;

import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.LocaleList;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.text.NumberFormat;
import java.util.IllformedLocaleException;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * KHANDAQ (task 25, batch 0; docs/APP-LANGUAGES.md 2.5, design/DESIGN.md "Digits"): the digits of our words, a fixed
 * zero per language of the set (AppLanguageList.ZERO_DIGITS, from tools/app-languages/digits.json), the same in the
 * three clients: Arabic-Indic in Arabic and Sindhi whatever the region, Extended Arabic-Indic in Persian, Pashto and
 * Punjabi in Shahmukhi, 0 to 9 in every other language. Asked of the language, never of the platform's own CLDR data,
 * which differs between Android versions (and gives Bengali its own digits, Arabic 0 to 9 in some regions).
 */
final class AppDigits
{
    private static final String TAG = "trifa.AppDigits";

    private AppDigits()
    {
    }

    /** The zero of the digits of {@code locale}'s language; '0' for a language outside the set. */
    static char zero(@Nullable final Locale locale)
    {
        if (locale == null)
        {
            return '0';
        }
        final int i = AppLanguages.index(locale);
        return i < 0 ? '0' : AppLanguageList.ZERO_DIGITS[i];
    }

    /**
     * {@code locale} with the numbering system of its language by the decided table ("ar-u-nu-arab", "fa-u-nu-arabext",
     * "bn-u-nu-latn"), so a number the platform formats for it (a translation's %d, the count of a plural, a date)
     * comes out in the digits AppDigits writes; the language, its region and its resources stay as they are. A language
     * outside the set is left as it is. Punjabi in Shahmukhi, which Android keeps as pa-PK, also takes its script
     * ("pa-Arab-PK-u-nu-arabext", AppLanguages.formatScript), so its months are Shahmukhi wherever the platform's data
     * would read pa-PK as Gurmukhi; its resources (values-pa-rPK) are those of the same script.
     */
    @Nullable
    static Locale withNumbering(@Nullable final Locale locale)
    {
        final int i = AppLanguages.index(locale);
        if (i < 0)
        {
            return locale;
        }
        final String numbering = AppLanguageList.NUMBERING_SYSTEMS[i];
        final String script = locale.getScript().isEmpty() ? AppLanguages.formatScript(i) : "";
        if (numbering.equals(locale.getUnicodeLocaleType("nu")) && script.isEmpty())
        {
            return locale;
        }
        try
        {
            final Locale.Builder builder = new Locale.Builder().setLocale(locale);
            if (!script.isEmpty())
            {
                builder.setScript(script);
            }
            return builder.setUnicodeLocaleKeyword("nu", numbering).build();
        }
        catch (IllformedLocaleException e)
        {
            return locale;
        }
    }

    /**
     * Puts the numbering system of its language into the first locale of {@code resources}, the one
     * Resources.getString(id, args) and getQuantityString format with, and into the default locale when that is the
     * same language. Called after Lingver set the language (it puts the plain locale back each time it sets one):
     * for the app, for every screen as it is made, and after a change of configuration a screen takes itself. The
     * digits are decoration, so nothing here stops a screen: whatever goes wrong, its locales stay as they were.
     */
    static void applyNumbering(@Nullable final Resources resources)
    {
        if (resources == null)
        {
            return;
        }
        try
        {
            numberFirstLocale(resources);
        }
        catch (RuntimeException e)
        {
            Log.w(TAG, "applyNumbering:EE:" + e.getMessage());
        }
    }

    private static void numberFirstLocale(@NonNull final Resources resources)
    {
        final Configuration configuration = resources.getConfiguration();
        final LocaleList locales = configuration.getLocales();
        if (locales.isEmpty())
        {
            return;
        }
        final Locale now = locales.get(0);
        final Locale wanted = withNumbering(now);
        if (wanted == null || wanted.equals(now))
        {
            return;
        }
        // KHANDAQ (21.12.2026): each locale once, for LocaleList throws on a repeat up to Android 11. The numbered
        // locale may stand further back already: the system puts the one of the app's resources into the default list,
        // and Lingver lists that whole list behind the plain one (ru, ru-u-nu-latn, en-US). On Android 9 every screen
        // of an app with a fixed language died here as it was made, so Khandaq did not open at all.
        final Set<Locale> all = new LinkedHashSet<>();
        all.add(wanted);
        for (int k = 1; k < locales.size(); k++)
        {
            all.add(locales.get(k));
        }
        final Configuration updated = new Configuration(configuration);
        updated.setLocales(new LocaleList(all.toArray(new Locale[0])));
        resources.updateConfiguration(updated, resources.getDisplayMetrics());
        if (AppLanguages.index(Locale.getDefault()) == AppLanguages.index(wanted))
        {
            Locale.setDefault(wanted);
        }
    }

    /** {@code locale}'s whole numbers ("1,234"), in the digits of its language. */
    @NonNull
    static NumberFormat integerFormat(@NonNull final Locale locale)
    {
        return withDigits(NumberFormat.getIntegerInstance(locale), locale);
    }

    /** {@code locale}'s numbers with their decimal sign, in the digits of its language. */
    @NonNull
    static NumberFormat numberFormat(@NonNull final Locale locale)
    {
        return withDigits(NumberFormat.getNumberInstance(locale), locale);
    }

    /** {@code locale}'s percentages ("125%", "125 %"), in the digits of its language. */
    @NonNull
    static NumberFormat percentFormat(@NonNull final Locale locale)
    {
        return withDigits(NumberFormat.getPercentInstance(locale), locale);
    }

    /** The format with the zero of {@code locale}'s language; its signs (decimal, grouping, percent) stay the locale's. */
    @NonNull
    static NumberFormat withDigits(@NonNull final NumberFormat format, @NonNull final Locale locale)
    {
        if (format instanceof DecimalFormat)
        {
            final DecimalFormat decimal = (DecimalFormat) format;
            final DecimalFormatSymbols symbols = decimal.getDecimalFormatSymbols();
            symbols.setZeroDigit(zero(locale));
            decimal.setDecimalFormatSymbols(symbols);
        }
        return format;
    }
}
