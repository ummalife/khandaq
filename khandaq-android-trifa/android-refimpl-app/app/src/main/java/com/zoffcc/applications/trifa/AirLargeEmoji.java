package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (01.12.2026, #102): whether a text is one to three emoji and nothing else, which the conversation draws
 * large and without a bubble (design/DESIGN.md, "Bubbles: the conversation on every client", Text and its meta). An
 * emoji is one grapheme cluster: a family joined by zero width joiners, a skin tone, a flag of two letters or of tags,
 * a keycap are one each. Pure, so the rule is tested without the platform's own tables, which differ by its version;
 * whether the app's set draws an emoji is asked after it (ChatBubbleUiHelper.is_sticker_style_emoji_message).
 */
final class AirLargeEmoji
{
    static final int MOST = 3;
    /** No three emoji are longer than this, so a longer text is not looked at. */
    static final int LONGEST = 96;

    private static final int JOINER = 0x200D;
    private static final int EMOJI_STYLE = 0xFE0F;
    private static final int KEYCAP = 0x20E3;
    private static final int TAG_END = 0xE007F;

    /** Signs of text that are an emoji only when the emoji style follows them. */
    private static final int[] STYLED = {0xA9, 0xAE, 0x203C, 0x2049, 0x2122, 0x2139};

    /** The other emoji below the supplementary planes: from, to. */
    private static final int[][] BASIC = {
            {0x2194, 0x2199}, {0x21A9, 0x21AA}, {0x231A, 0x231B}, {0x2328, 0x2328}, {0x23CF, 0x23CF}, {0x23E9, 0x23F3},
            {0x23F8, 0x23FA}, {0x24C2, 0x24C2}, {0x25AA, 0x25AB}, {0x25B6, 0x25B6}, {0x25C0, 0x25C0}, {0x25FB, 0x25FE},
            {0x2600, 0x2604}, {0x260E, 0x260E}, {0x2611, 0x2611}, {0x2614, 0x2615}, {0x2618, 0x2618}, {0x261D, 0x261D},
            {0x2620, 0x2620}, {0x2622, 0x2623}, {0x2626, 0x2626}, {0x262A, 0x262A}, {0x262E, 0x262F}, {0x2638, 0x263A},
            {0x2640, 0x2640}, {0x2642, 0x2642}, {0x2648, 0x2653}, {0x265F, 0x2660}, {0x2663, 0x2663}, {0x2665, 0x2666},
            {0x2668, 0x2668}, {0x267B, 0x267B}, {0x267E, 0x267F}, {0x2692, 0x2697}, {0x2699, 0x2699}, {0x269B, 0x269C},
            {0x26A0, 0x26A1}, {0x26A7, 0x26A7}, {0x26AA, 0x26AB}, {0x26B0, 0x26B1}, {0x26BD, 0x26BE}, {0x26C4, 0x26C5},
            {0x26C8, 0x26C8}, {0x26CE, 0x26CF}, {0x26D1, 0x26D1}, {0x26D3, 0x26D4}, {0x26E9, 0x26EA}, {0x26F0, 0x26F5},
            {0x26F7, 0x26FA}, {0x26FD, 0x26FD}, {0x2702, 0x2702}, {0x2705, 0x2705}, {0x2708, 0x270D}, {0x270F, 0x270F},
            {0x2712, 0x2712}, {0x2714, 0x2714}, {0x2716, 0x2716}, {0x271D, 0x271D}, {0x2721, 0x2721}, {0x2728, 0x2728},
            {0x2733, 0x2734}, {0x2744, 0x2744}, {0x2747, 0x2747}, {0x274C, 0x274C}, {0x274E, 0x274E}, {0x2753, 0x2755},
            {0x2757, 0x2757}, {0x2763, 0x2764}, {0x2795, 0x2797}, {0x27A1, 0x27A1}, {0x27B0, 0x27B0}, {0x27BF, 0x27BF},
            {0x2934, 0x2935}, {0x2B05, 0x2B07}, {0x2B1B, 0x2B1C}, {0x2B50, 0x2B50}, {0x2B55, 0x2B55}, {0x3030, 0x3030},
            {0x303D, 0x303D}, {0x3297, 0x3297}, {0x3299, 0x3299}};

    private AirLargeEmoji()
    {
    }

    /** One to three emoji and nothing else; the white space around them does not count. */
    static boolean is(@Nullable final CharSequence text)
    {
        if (text == null)
        {
            return false;
        }
        int from = 0;
        int to = text.length();
        while (from < to && Character.isWhitespace(text.charAt(from)))
        {
            from++;
        }
        while (to > from && Character.isWhitespace(text.charAt(to - 1)))
        {
            to--;
        }
        if (from == to || to - from > LONGEST)
        {
            return false;
        }
        int count = 0;
        int at = from;
        while (at < to)
        {
            at = cluster(text, at, to);
            if (at < 0 || ++count > MOST)
            {
                return false;
            }
        }
        return true;
    }

    /** Where the emoji that starts at {@code at} ends, or -1 when none does. */
    private static int cluster(final CharSequence text, final int at, final int to)
    {
        final int first = codePoint(text, at, to);
        if (isLetterOfFlag(first))
        {
            final int second = at + 2;
            return isLetterOfFlag(codePoint(text, second, to)) ? second + 2 : -1;
        }
        if ((first >= '0' && first <= '9') || first == '#' || first == '*')
        {
            final int next = codePoint(text, at + 1, to) == EMOJI_STYLE ? at + 2 : at + 1;
            return codePoint(text, next, to) == KEYCAP ? next + 1 : -1;
        }
        int end = element(text, at, to);
        while (end >= 0 && codePoint(text, end, to) == JOINER)
        {
            end = element(text, end + 1, to);
        }
        return end;
    }

    /** One emoji of a joined sequence: its base, then its style, its skin tone or the tags of a flag. */
    private static int element(final CharSequence text, final int at, final int to)
    {
        final int base = codePoint(text, at, to);
        final boolean styled = isStyled(base);
        if (base < 0 || isLetterOfFlag(base) || !(styled || isBasic(base) || isPictograph(base)))
        {
            return -1;
        }
        int end = at + Character.charCount(base);
        final int next = codePoint(text, end, to);
        if (styled && next != EMOJI_STYLE)
        {
            return -1;
        }
        if (next == EMOJI_STYLE)
        {
            end++;
        }
        if (isSkinTone(codePoint(text, end, to)))
        {
            end += 2;
        }
        if (isTag(codePoint(text, end, to)))
        {
            int tag = codePoint(text, end, to);
            while (isTag(tag))
            {
                end += 2;
                tag = codePoint(text, end, to);
            }
            if (tag != TAG_END)
            {
                return -1;
            }
            end += 2;
        }
        return end;
    }

    /** The code point at {@code at}, or -1 at the end. */
    private static int codePoint(final CharSequence text, final int at, final int to)
    {
        return at < to ? Character.codePointAt(text, at) : -1;
    }

    private static boolean isLetterOfFlag(final int c)
    {
        return c >= 0x1F1E6 && c <= 0x1F1FF;
    }

    private static boolean isSkinTone(final int c)
    {
        return c >= 0x1F3FB && c <= 0x1F3FF;
    }

    private static boolean isTag(final int c)
    {
        return c >= 0xE0020 && c < TAG_END;
    }

    private static boolean isStyled(final int c)
    {
        for (final int styled : STYLED)
        {
            if (styled == c)
            {
                return true;
            }
        }
        return false;
    }

    private static boolean isBasic(final int c)
    {
        int low = 0;
        int high = BASIC.length - 1;
        while (low <= high)
        {
            final int middle = (low + high) >>> 1;
            if (c < BASIC[middle][0])
            {
                high = middle - 1;
            }
            else if (c > BASIC[middle][1])
            {
                low = middle + 1;
            }
            else
            {
                return true;
            }
        }
        return false;
    }

    /** The pictographs of the supplementary planes: the emoji blocks, and the signs in boxes. */
    private static boolean isPictograph(final int c)
    {
        return c == 0x1F004 || c == 0x1F0CF || (c >= 0x1F170 && c <= 0x1F171) || (c >= 0x1F17E && c <= 0x1F17F)
               || c == 0x1F18E || (c >= 0x1F191 && c <= 0x1F19A) || (c >= 0x1F201 && c <= 0x1F202) || c == 0x1F21A
               || c == 0x1F22F || (c >= 0x1F232 && c <= 0x1F23A) || (c >= 0x1F250 && c <= 0x1F251)
               || (c >= 0x1F300 && c <= 0x1F64F) || (c >= 0x1F680 && c <= 0x1F6FF) || (c >= 0x1F7E0 && c <= 0x1F7F0)
               || (c >= 0x1F90C && c <= 0x1F9FF) || (c >= 0x1FA70 && c <= 0x1FAFF);
    }
}
