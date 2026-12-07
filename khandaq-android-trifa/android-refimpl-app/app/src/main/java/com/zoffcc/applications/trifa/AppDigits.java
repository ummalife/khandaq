package com.zoffcc.applications.trifa;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.text.NumberFormat;
import java.util.Locale;

/**
 * KHANDAQ (task 25, batch 0; docs/APP-LANGUAGES.md 2.5, design/DESIGN.md "Digits"): the digits of our words, a fixed
 * zero per language of the set (AppLanguageList.ZERO_DIGITS, from tools/app-languages/digits.json), the same in the
 * three clients: Arabic-Indic in Arabic whatever the region, Extended Arabic-Indic in Persian and Pashto, 0 to 9 in
 * every other language. Asked of the language, never of the platform's own CLDR data, which differs between Android
 * versions (and gives Bengali its own digits, Arabic 0 to 9 in some regions).
 */
final class AppDigits
{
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
                return AppLanguageList.ZERO_DIGITS[i];
            }
        }
        return '0';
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
