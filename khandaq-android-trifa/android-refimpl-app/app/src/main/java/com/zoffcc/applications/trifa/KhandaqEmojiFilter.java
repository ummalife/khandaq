package com.zoffcc.applications.trifa;

import com.vanniktech.emoji.emoji.Emoji;

/**
 * KHANDAQ (user request, 17 Aug 2026; task 27, docs/DESIGN-emoji.md): which emoji the in-app picker refuses to offer,
 * and whether the person asked for the emoji of living beings to be hidden too.
 *
 * <p>The lists are the rules every client shares (tools/emoji/emoji_rules.json, read through {@link
 * KhandaqEmojiRules}): LGBT imagery, devils and demons, intoxicants and pork, idols, amulets and fortune-telling,
 * sorcery, the obscene, gambling, smoking, swimwear, and the symbols and festivals of other religions are removed for
 * everyone. The mosque, the Kaaba, the star and crescent, the prayer beads and the hands raised in dua stay. Matched by
 * code point in every spelling and skin tone, never by shortcode: the shortcodes of the set are an implementation
 * detail of the dependency.
 *
 * <p>Received messages and reactions are drawn without them too ({@link KhandaqEmojiShown}): the history keeps the
 * message as it came.
 */
final class KhandaqEmojiFilter
{
    private KhandaqEmojiFilter()
    {
    }

    /**
     * @return true when the picker must not offer this emoji at all, whatever the setting.
     *
     * Never throws: a filter that crashes takes the whole emoji keyboard down with it, and an emoji
     * shown by mistake is a far smaller problem than a chat screen that cannot open its keyboard.
     */
    static boolean isBlocked(final Emoji emoji)
    {
        try
        {
            if (emoji == null)
            {
                return true;
            }

            final String unicode = emoji.getUnicode();
            if (unicode == null || unicode.isEmpty())
            {
                return false;
            }
            return !KhandaqEmojiRules.offered(unicode, false);
        }
        catch (Exception e)
        {
            return false;
        }
    }

    /**
     * KHANDAQ (owner, 2026-11-14; QA live F14): whether a joined (ZWJ) sequence in a message is one the rules remove.
     * Such a sequence is never drawn as one picture or one glyph of the system font ({@link KhandaqJoinedEmoji}); since
     * task 27 it is not drawn at all ({@link KhandaqEmojiShown}). Every spelling and skin tone. Never throws.
     */
    static boolean isBlockedSequence(final String sequence)
    {
        try
        {
            if (sequence == null || sequence.isEmpty())
            {
                return false;
            }
            return !KhandaqEmojiRules.offered(sequence, false);
        }
        catch (Exception e)
        {
            return false;
        }
    }

    /**
     * @return true when the user asked for emoji depicting living beings to be hidden as well.
     *
     * Behind a setting, off by default, because "living beings" is most of the standard set (every
     * face, person and animal) and switching it on unasked would gut the emoji keyboard for
     * every other user of the app. The people who want it can turn it on; nobody else is surprised.
     */
    static boolean hideLivingBeings()
    {
        return MainActivity.PREF__hide_living_being_emoji;
    }
}
