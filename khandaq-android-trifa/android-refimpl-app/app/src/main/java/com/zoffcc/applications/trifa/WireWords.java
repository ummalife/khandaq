package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.res.Configuration;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * KHANDAQ (task 25, batch 0; docs/APP-LANGUAGES.md 2.2, decision 5): the words a writer puts on the wire, the label
 * of a quote ("Photo", "Album: 1 photo, 1 video"), the name of ours in the head of a reply and the line of a forward,
 * are read by the clients out there in English, Russian, Arabic and Chinese only (tools/replies and tools/forwards
 * "wireLanguages"). A writer whose language is one of them writes its own words; any other writes the English ones,
 * and every receiver shows the words of its own language.
 */
final class WireWords
{
    /** The languages whose words every client reads. */
    static final List<String> LANGUAGES = Collections.unmodifiableList(Arrays.asList("en", "ru", "ar", "zh"));

    private WireWords()
    {
    }

    /** Whether a writer in {@code locale}'s language (the set's code, AppLanguages) puts its own words on the wire. */
    static boolean ownWords(@Nullable final Locale locale)
    {
        final String code = AppLanguages.code(locale);
        return code != null && LANGUAGES.contains(code);
    }

    /** The context to take a word of the wire from: the app's own in those four languages, an English one otherwise. */
    @NonNull
    static Context context(@NonNull final Context context)
    {
        if (ownWords(AirUi.locale(context)))
        {
            return context;
        }
        final Configuration english = new Configuration(context.getResources().getConfiguration());
        english.setLocale(Locale.ENGLISH);
        return context.createConfigurationContext(english);
    }
}
