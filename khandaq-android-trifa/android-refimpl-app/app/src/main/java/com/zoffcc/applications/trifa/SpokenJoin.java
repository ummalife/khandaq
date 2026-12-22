package com.zoffcc.applications.trifa;

import android.content.Context;

import androidx.annotation.Nullable;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (accessibility B, 22.12.2026, docs/SPOKEN.md): what TalkBack hears between the parts of one text the app
 * puts together for it, in the language of the app: between the parts of a list ("Amina, online"; "،" in Arabic,
 * "、" in Japanese), between a label and its value ("Key: 5A3F"), and between two sentences ("۔" in Urdu). The code
 * wrote ", ", ": " and ". " in every language. Each separator is the text between the two parts of a format of the
 * language (air_spoken_parts_format, air_spoken_label_format, air_spoken_sentences_format), so the translation
 * memory holds it as it holds the language's other formats of two parts. Only the separator comes from here: each
 * place keeps its own rule for a part that is empty or ends with a full stop.
 */
final class SpokenJoin
{
    private static final String FIRST = "%1$s";
    private static final String SECOND = "%2$s";

    /** The separators the code wrote before, those of English: for a helper tested without the resources. */
    static final SpokenJoin ENGLISH = new SpokenJoin(", ", ": ", ". ");

    /** Between the parts of a list: ", " in English. */
    final String parts;
    /** Between a label and its value: ": " in English. */
    final String label;
    /** Between two sentences: ". " in English. */
    final String sentences;

    private SpokenJoin(final String parts, final String label, final String sentences)
    {
        this.parts = parts;
        this.label = label;
        this.sentences = sentences;
    }

    /** The separators of the language the words of {@code context} are in. */
    static SpokenJoin of(final Context context)
    {
        return new SpokenJoin(between(context.getString(R.string.air_spoken_parts_format), ENGLISH.parts),
                              between(context.getString(R.string.air_spoken_label_format), ENGLISH.label),
                              between(context.getString(R.string.air_spoken_sentences_format), ENGLISH.sentences));
    }

    /**
     * The text between the two parts of {@code format}: ", " of "%1$s, %2$s", "،" and its space of "%1$s، %2$s";
     * {@code otherwise} for a format that is not the first part, a separator and the second part, in that order.
     */
    static String between(@Nullable final String format, final String otherwise)
    {
        if (format == null || !format.startsWith(FIRST) || !format.endsWith(SECOND)
            || format.length() <= FIRST.length() + SECOND.length())
        {
            return otherwise;
        }
        final String separator = format.substring(FIRST.length(), format.length() - SECOND.length());
        return separator.contains("%") ? otherwise : separator;
    }
}
