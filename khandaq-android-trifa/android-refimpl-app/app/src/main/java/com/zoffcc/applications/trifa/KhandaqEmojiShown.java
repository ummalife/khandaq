package com.zoffcc.applications.trifa;

import android.content.Context;
import android.text.InputFilter;
import android.text.Spanned;

import androidx.annotation.Nullable;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (task 27, docs/DESIGN-emoji.md): the emoji rules ({@link KhandaqEmojiRules}) with this device's Settings >
 * Hide emoji of living beings, for everything the app draws, offers, copies, forwards and sends.
 *
 * <p>Drawn: a received or sent message, a reply quote, the pinned bar, the list of chats, a notification, a caption, a
 * reaction are drawn without the emoji the rules hide; a text with nothing visible left says "Emoji hidden". Typed: the
 * field, Copy and Forward never hold a removed emoji. The history keeps every message as it came.
 */
final class KhandaqEmojiShown
{
    private KhandaqEmojiShown()
    {
    }

    /**
     * Settings > Hide emoji of living beings, as the app last read or switched it (MainApplication, MainActivity,
     * SettingsTabFragment set it with MainActivity.PREF__hide_living_being_emoji). Kept here, apart from
     * MainActivity, so that what draws can ask it anywhere, a JVM test included.
     */
    private static volatile boolean hiding;

    static boolean hidesLivingBeings()
    {
        return hiding;
    }

    static void setHidesLivingBeings(final boolean hide)
    {
        hiding = hide;
    }

    /** The text as it is drawn here: without the emoji the rules hide. */
    static String drawn(@Nullable final CharSequence text)
    {
        return text == null ? "" : KhandaqEmojiRules.drawn(text, hidesLivingBeings());
    }

    /** Whether the text is drawn as the line "Emoji hidden". */
    static boolean showsHiddenNote(@Nullable final CharSequence text)
    {
        return text != null && KhandaqEmojiRules.hiddenNote(text, hidesLivingBeings());
    }

    /** The text as drawn, or "Emoji hidden" when the text had something and nothing visible is left of it. */
    static String line(final Context context, @Nullable final CharSequence text)
    {
        if (text == null)
        {
            return "";
        }
        final boolean hide = hidesLivingBeings();
        if (KhandaqEmojiRules.hiddenNote(text, hide))
        {
            return context.getString(R.string.emoji_hidden);
        }
        return KhandaqEmojiRules.drawn(text, hide);
    }

    /** The text as drawn, or nothing when nothing visible is left of it (a caption, a status that goes). */
    static String lineOrNothing(@Nullable final CharSequence text)
    {
        final String drawn = drawn(text);
        return KhandaqEmojiRules.isBlank(drawn) ? "" : drawn;
    }

    /** Whether a picker, the quick reactions or a reaction of ours may offer or use the emoji here. */
    static boolean offered(@Nullable final String emoji)
    {
        return emoji != null && KhandaqEmojiRules.offered(emoji, hidesLivingBeings());
    }

    /** The text as it is sent, copied or forwarded: without the removed emoji. */
    static String typed(@Nullable final CharSequence text)
    {
        return text == null ? "" : KhandaqEmojiRules.typed(text);
    }

    /**
     * The words of a message before they are set (AirTranscript.beforeText): drawn, or "Emoji hidden".
     *
     * @return whether they became the line "Emoji hidden", which is drawn in the meta ink
     */
    static boolean draw(final Context context, @Nullable final MessageReplyHelper.ParsedMessage parsed)
    {
        if (parsed == null || parsed.bodyText == null)
        {
            return false;
        }
        final boolean note = showsHiddenNote(parsed.bodyText);
        parsed.bodyText = note ? context.getString(R.string.emoji_hidden) : drawn(parsed.bodyText);
        return note;
    }

    /** The same of a group's message. */
    static boolean draw(final Context context, @Nullable final GroupMentionHelper.ParsedGroupText parsed)
    {
        if (parsed == null || parsed.bodyText == null)
        {
            return false;
        }
        final boolean note = showsHiddenNote(parsed.bodyText);
        parsed.bodyText = note ? context.getString(R.string.emoji_hidden) : drawn(parsed.bodyText);
        return note;
    }

    /**
     * The filter of a field: a removed emoji typed with the system keyboard (which no app can filter) or pasted does
     * not enter it. Living beings are typed as the person chose.
     */
    static final class FieldFilter implements InputFilter
    {
        @Override
        public CharSequence filter(final CharSequence source, final int start, final int end, final Spanned dest,
                                   final int dstart, final int dend)
        {
            try
            {
                final CharSequence typed = source.subSequence(start, end);
                final String kept = KhandaqEmojiRules.typed(typed);
                return kept.contentEquals(typed) ? null : kept;
            }
            catch (Exception e)
            {
                return null;
            }
        }
    }
}
