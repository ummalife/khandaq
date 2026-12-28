package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (task 54, docs/CHATLIST-LINE.md rules 1 to 5): the words of a text as the line under a chat's name shows
 * them, as every client shows them: its line breaks spaces, without what is no words before its first word and after
 * its last one, but the joining points right after the last word, which are part of it (the selector of an emoji, the
 * tags of a flag), and the marks of direction at the ends, which set the direction of the line and stay in their
 * order. Between two words everything stays; the row cuts the line to its width as before. The sets are those of
 * tools/chatlist-line/line_vectors.json (Unicode 15.1), which ChatListLineVectorsTest reads with every case of the
 * line. Nothing of Android is in here.
 */
final class ChatListLine
{
    /** Rule 1: the line breaks, each of them a space; CR LF is one. */
    static final int[] LINE_BREAKS = {0x000A, 0x000D, 0x0085, 0x2028, 0x2029};

    /**
     * Rule 2: what is no words, from, to: White_Space, Default_Ignorable_Code_Point and U+2800. The blank of the emoji
     * rules (KhandaqEmojiRules) is among them and stays as it is.
     */
    static final int[][] NO_WORDS = {
            {0x0009, 0x000D}, {0x0020, 0x0020}, {0x0085, 0x0085}, {0x00A0, 0x00A0}, {0x00AD, 0x00AD}, {0x034F, 0x034F},
            {0x061C, 0x061C}, {0x115F, 0x1160}, {0x1680, 0x1680}, {0x17B4, 0x17B5}, {0x180B, 0x180F}, {0x2000, 0x200F},
            {0x2028, 0x202F}, {0x205F, 0x206F}, {0x2800, 0x2800}, {0x3000, 0x3000}, {0x3164, 0x3164}, {0xFE00, 0xFE0F},
            {0xFEFF, 0xFEFF}, {0xFFA0, 0xFFA0}, {0xFFF0, 0xFFF8}, {0x1BCA0, 0x1BCA3}, {0x1D173, 0x1D17A},
            {0xE0000, 0xE0FFF}};

    /**
     * Rule 4: those of them that join the code point before them, as a grapheme cluster takes them: the combining
     * grapheme joiner, the inherent vowels of Khmer, the free variation selectors of Mongolian, the zero width
     * non-joiner and joiner, the variation selectors and the tags.
     */
    static final int[][] JOINING = {
            {0x034F, 0x034F}, {0x17B4, 0x17B5}, {0x180B, 0x180D}, {0x180F, 0x180F}, {0x200C, 0x200D}, {0xFE00, 0xFE0F},
            {0xE0020, 0xE007F}, {0xE0100, 0xE01EF}};

    /**
     * Rule 4: those of them that stay at the ends, in their order, as they set the direction of the line: the Arabic
     * letter mark, the left-to-right and right-to-left marks, the embeddings and overrides, and the isolates.
     */
    static final int[][] DIRECTION = {{0x061C, 0x061C}, {0x200E, 0x200F}, {0x202A, 0x202E}, {0x2066, 0x2069}};

    private ChatListLine()
    {
    }

    /**
     * The words of {@code text} as the line shows them (rules 1 to 4), or null when it has none (rule 3): an empty
     * text, one of spaces, of fillers, of blanks of Braille or of marks of direction alone.
     */
    @Nullable
    static String words(@Nullable final CharSequence text)
    {
        if (text == null)
        {
            return null;
        }
        final int[] points = new int[text.length()];
        int size = 0;
        int previous = -1;
        for (int i = 0; i < text.length(); )
        {
            final int point = Character.codePointAt(text, i);
            i += Character.charCount(point);
            final boolean lineFeedOfCrLf = (point == 0x000A) && (previous == 0x000D);
            previous = point;
            if (!lineFeedOfCrLf)
            {
                points[size++] = isLineBreak(point) ? 0x0020 : point;
            }
        }
        int first = -1;
        int last = -1;
        for (int i = 0; i < size; i++)
        {
            if (!isNoWords(points[i]))
            {
                if (first < 0)
                {
                    first = i;
                }
                last = i;
            }
        }
        if (first < 0)
        {
            return null;
        }
        int end = last + 1;
        while ((end < size) && in(JOINING, points[end]))
        {
            end++;
        }
        final StringBuilder line = new StringBuilder(text.length());
        for (int i = 0; i < first; i++)
        {
            if (in(DIRECTION, points[i]))
            {
                line.appendCodePoint(points[i]);
            }
        }
        for (int i = first; i < end; i++)
        {
            line.appendCodePoint(points[i]);
        }
        for (int i = end; i < size; i++)
        {
            if (in(DIRECTION, points[i]))
            {
                line.appendCodePoint(points[i]);
            }
        }
        return line.toString();
    }

    /** Whether {@code point} is no words (rule 2). */
    static boolean isNoWords(final int point)
    {
        // The printable ASCII, most of what a text holds, at once.
        if ((point > 0x0020) && (point < 0x007F))
        {
            return false;
        }
        return in(NO_WORDS, point);
    }

    private static boolean isLineBreak(final int point)
    {
        for (final int lineBreak : LINE_BREAKS)
        {
            if (point == lineBreak)
            {
                return true;
            }
        }
        return false;
    }

    private static boolean in(final int[][] ranges, final int point)
    {
        for (final int[] range : ranges)
        {
            if ((point >= range[0]) && (point <= range[1]))
            {
                return true;
            }
        }
        return false;
    }
}
