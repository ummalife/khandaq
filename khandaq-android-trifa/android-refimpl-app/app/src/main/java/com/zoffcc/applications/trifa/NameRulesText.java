package com.zoffcc.applications.trifa;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.khandaq.messenger.R;

import java.util.Locale;

/**
 * KHANDAQ (docs/NAMES.md §3.2, §5.2): the words of NameRules in the language of the device: the error under a name
 * field, and the label of a name that cleans to nothing ("Member #A1B2C3" / "Contact #A1B2C3").
 */
final class NameRulesText
{
    private NameRulesText()
    {
    }

    /** The words of the app by resource id (Context::getString). */
    interface Templates
    {
        String get(int id);
    }

    /** The text under the field for an invalid verdict; "" for a valid one. Inserted values are isolated. */
    static String message(@NonNull final Context context, @NonNull final NameRules.Verdict verdict)
    {
        final Locale locale = context.getResources().getConfiguration().getLocales().get(0);
        return message(context::getString, verdict, locale);
    }

    static String message(@NonNull final Templates words, @NonNull final NameRules.Verdict verdict,
                          @NonNull final Locale locale)
    {
        if (verdict.valid || verdict.code == null)
        {
            return "";
        }
        switch (verdict.code)
        {
            case NameRules.CODE_EMPTY:
                return words.get(R.string.name_error_empty);
            case NameRules.CODE_TOO_LONG:
                return String.format(locale, words.get(R.string.name_error_too_long), intParam(verdict, "remove"));
            case NameRules.CODE_MARKUP:
                return words.get(R.string.name_error_markup);
            case NameRules.CODE_DIGIT:
                return String.format(locale, words.get(R.string.name_error_digit), isolatedParam(verdict, "char"));
            case NameRules.CODE_PUNCTUATION:
                return String.format(locale, words.get(R.string.name_error_punctuation),
                                     isolatedParam(verdict, "char"));
            case NameRules.CODE_SYMBOL:
                return String.format(locale, words.get(R.string.name_error_symbol), isolatedParam(verdict, "char"));
            case NameRules.CODE_EMOJI:
                return words.get(R.string.name_error_emoji);
            case NameRules.CODE_SPACE:
                return words.get(R.string.name_error_space);
            case NameRules.CODE_DOUBLE_SPACE:
                return words.get(R.string.name_error_double_space);
            case NameRules.CODE_INVISIBLE:
                return words.get(R.string.name_error_invisible);
            case NameRules.CODE_UNSUPPORTED:
                return words.get(R.string.name_error_unsupported);
            case NameRules.CODE_MARK_WITHOUT_LETTER:
                return words.get(R.string.name_error_mark_without_letter);
            case NameRules.CODE_TOO_MANY_MARKS:
                return String.format(locale, words.get(R.string.name_error_too_many_marks), intParam(verdict, "max"));
            case NameRules.CODE_COMPAT_CHAR:
                return String.format(locale, words.get(R.string.name_error_compat_char),
                                     isolatedParam(verdict, "char"));
            case NameRules.CODE_MIXED_SCRIPT:
                return String.format(locale, words.get(R.string.name_error_mixed_script),
                                     isolatedParam(verdict, "word"));
            case NameRules.CODE_NO_LETTER:
                return words.get(R.string.name_error_no_letter);
            case NameRules.CODE_MIXED_DIGITS:
                return String.format(locale, words.get(R.string.name_error_mixed_digits),
                                     isolatedParam(verdict, "char"));
            case NameRules.CODE_USERNAME_SPACE:
                return words.get(R.string.name_error_username_space);
            default:
                return words.get(R.string.name_error_unsupported);
        }
    }

    private static int intParam(final NameRules.Verdict verdict, final String key)
    {
        final Object v = verdict.params.get(key);
        return v instanceof Integer ? (Integer) v : 0;
    }

    private static String isolatedParam(final NameRules.Verdict verdict, final String key)
    {
        final Object v = verdict.params.get(key);
        return NameRules.isolate(v instanceof String ? (String) v : "");
    }

    /** "Member #%1$s" in the language of the device; English when no context is at hand (a unit test). */
    static String memberLabelFormat(@Nullable final Context context)
    {
        return labelFormatFor(rightToLeft(context), format(context, R.string.name_fallback_member, "Member #%1$s"));
    }

    /** "Contact #%1$s" in the language of the device; English when no context is at hand. */
    static String contactLabelFormat(@Nullable final Context context)
    {
        return labelFormatFor(rightToLeft(context), format(context, R.string.name_fallback_contact, "Contact #%1$s"));
    }

    /**
     * KHANDAQ (task 25, batch 0): a label format as the screen shows it: in a right-to-left language the mark of the
     * key between LRI and PDI (NameRules.isolateKeyTag), else as it is.
     */
    static String labelFormatFor(final boolean rightToLeft, final String format)
    {
        return rightToLeft ? NameRules.isolateKeyTag(format) : format;
    }

    private static boolean rightToLeft(@Nullable final Context context)
    {
        return context != null && AppLanguages.rightToLeft(AirUi.locale(context));
    }

    private static String format(@Nullable final Context context, final int id, final String english)
    {
        if (context == null)
        {
            return english;
        }
        try
        {
            return context.getString(id);
        }
        catch (RuntimeException e)
        {
            return english;
        }
    }

    /** §5.1 + §5.2 for a group member: the cleaned name, or "Member #A1B2C3". */
    static String member(@Nullable final Context context, @Nullable final String raw, @Nullable final String key)
    {
        return NameRules.displayName(raw, key, memberLabelFormat(context));
    }

    /** §5.1 + §5.2 for a contact: the cleaned name, or "Contact #A1B2C3". */
    static String contact(@Nullable final Context context, @Nullable final String raw, @Nullable final String key)
    {
        return NameRules.displayName(raw, key, contactLabelFormat(context));
    }
}
