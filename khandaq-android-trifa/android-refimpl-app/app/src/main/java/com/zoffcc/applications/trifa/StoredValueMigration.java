package com.zoffcc.applications.trifa;

import android.content.SharedPreferences;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * KHANDAQ (task 25, batch 0; docs/APP-LANGUAGES.md, rule 8): a list preference stores the item of its value array, and
 * until this version Russian, Arabic and Chinese carried value arrays of their own. Audio quality stored "0" for High
 * there (English stores "0" for Low, and MainActivity reads "0" as 16 kbit/s), as every language did from 0.2.46 to
 * 0.2.99; the sample rate stored the translated word for "Auto", which MainActivity compares with "Auto". The value
 * arrays are English only now, and what was stored under the old ones is put back here once, before any screen reads
 * it.
 *
 * <p>The defaults of pref_general.xml are written only when a screen of Settings first inflates it (ListPreference
 * persists its default there), so a stored "0" was never a default: it was picked. It was the pick of High in every
 * language from 0.2.46 to 0.2.99 and in ru, ar and zh in 0.2.100; only a pick of Low in English in 0.2.100 or of
 * "low (6 kb/s)" before 0.2.46 stored it for Low. So "0" becomes High in any language, erring towards quality; "1"
 * is Medium in both orders, and "2" stays: it is the default too.
 */
final class StoredValueMigration
{
    /** Set once the stored values were put back; a value stored after it is the pick of the arrays of today. */
    static final String DONE_KEY = "khandaq_stored_values_v1";
    static final String AUDIO_QUALITY_KEY = "higher_audio_quality";
    /** The value of High in pref_higher_audio_quality_values. */
    static final String HIGH = "2";
    /** What High stored under the old, translated order of the values. */
    static final String HIGH_STORED_WRONG = "0";
    static final String SAMPLE_RATE_KEY = "min_audio_samplingrate_out";
    static final String AUTO = "Auto";
    /** pref_min_audio_samplingrate_out_values: anything else stored under the key was a translation of Auto. */
    static final List<String> SAMPLE_RATES = Collections.unmodifiableList(Arrays.asList(AUTO, "8000", "16000",
                                                                                        "48000"));

    private StoredValueMigration()
    {
    }

    /** Puts the stored values back once; writes no default where nothing is stored. */
    static void migrateOnce(final SharedPreferences prefs)
    {
        try
        {
            if (prefs.getBoolean(DONE_KEY, false))
            {
                return;
            }
        }
        catch (ClassCastException e)
        {
            // A value of another type under our own key: it was not this migration that ran.
        }
        final SharedPreferences.Editor editor = prefs.edit();
        if (HIGH_STORED_WRONG.equals(storedString(prefs, AUDIO_QUALITY_KEY)))
        {
            editor.putString(AUDIO_QUALITY_KEY, HIGH);
        }
        final String rate = storedString(prefs, SAMPLE_RATE_KEY);
        if (rate != null && !SAMPLE_RATES.contains(rate))
        {
            editor.putString(SAMPLE_RATE_KEY, AUTO);
        }
        editor.putBoolean(DONE_KEY, true).apply();
    }

    /** The string stored under {@code key}; null when there is none, or a value of another type is left as it is. */
    private static String storedString(final SharedPreferences prefs, final String key)
    {
        try
        {
            return prefs.getString(key, null);
        }
        catch (ClassCastException e)
        {
            return null;
        }
    }
}
