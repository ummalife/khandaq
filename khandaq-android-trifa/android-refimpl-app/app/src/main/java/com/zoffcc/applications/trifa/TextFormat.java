package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * KHANDAQ (X-6, docs/TEXT-FORMATTING.md, MSG-32): the marks of text formatting, *bold*, /italic/, _underline_, ~strike~,
 * `code` and the ``` block, their doubled forms, and the quote lines, found as the contract finds them: a port of the
 * reference of tools/text-formatting/build_format_vectors.py, run over format_vectors.json by TextFormatVectorsTest.
 * Pure Java: the bubble puts what it finds on its words (EmojiTextViewLinks).
 *
 * <p>The words are read one code point at a time, as the reference reads them; what comes out is given per UTF-16 unit
 * of the words, as a view's spans are.
 */
final class TextFormat
{
    /** The choices of Settings > Chats > Text formatting (section 1), as stored in {@code text_formatting}. */
    static final int OFF = 0;
    static final int KEEP = 1;
    static final int HIDE = 2;

    static final int BOLD = 1;
    static final int ITALIC = 1 << 1;
    static final int UNDERLINE = 1 << 2;
    static final int STRIKE = 1 << 3;
    static final int CODE = 1 << 4;

    /** What a code block holds at most, and how long the words may be to be formatted at all (UTF-16 units). */
    static final int BLOCK_MAX = 8000;
    static final int WORDS_MAX = 16000;

    /** The marks in the order their spans are found (section 3.4), and the style of each. */
    static final String[] SIGNS = {"```", "`", "/", "*", "_", "~", "**", "//", "__", "~~"};
    static final int[] STYLES = {CODE, CODE, ITALIC, BOLD, UNDERLINE, STRIKE, BOLD, ITALIC, UNDERLINE, STRIKE};

    /** White space (section 3.1): Unicode's White_Space property. */
    static final int[] WHITE_SPACE = {0x09, 0x0A, 0x0B, 0x0C, 0x0D, 0x20, 0x85, 0xA0, 0x1680, 0x2000, 0x2001, 0x2002,
                                      0x2003, 0x2004, 0x2005, 0x2006, 0x2007, 0x2008, 0x2009, 0x200A, 0x2028, 0x2029,
                                      0x202F, 0x205F, 0x3000};

    /** The signs of the marks: never the punctuation that bounds a span. */
    static final String MARK_SIGNS = "*/_~`";

    /** What starts a quote line (section 3.8). */
    static final int[] QUOTE_SIGNS = {'>', 0xFF1E};

    /** A keycap: one of these, then U+FE0F or not, then U+20E3. */
    static final String KEYCAP_BASES = "#*0123456789";

    /**
     * The emoji that may stand right after a closing mark (section 3.1): docs/NAMES.md's tables (Extended_Pictographic
     * and the skin tones of Unicode 15.1, with the letters of flags), as format_vectors.json lists them.
     */
    static final int[][] EMOJI_RANGES = {
            {0x00A9, 0x00A9}, {0x00AE, 0x00AE}, {0x203C, 0x203C}, {0x2049, 0x2049}, {0x2122, 0x2122}, {0x2139, 0x2139},
            {0x2194, 0x2199}, {0x21A9, 0x21AA}, {0x231A, 0x231B}, {0x2328, 0x2328}, {0x2388, 0x2388}, {0x23CF, 0x23CF},
            {0x23E9, 0x23F3}, {0x23F8, 0x23FA}, {0x24C2, 0x24C2}, {0x25AA, 0x25AB}, {0x25B6, 0x25B6}, {0x25C0, 0x25C0},
            {0x25FB, 0x25FE}, {0x2600, 0x2605}, {0x2607, 0x2612}, {0x2614, 0x2685}, {0x2690, 0x2705}, {0x2708, 0x2712},
            {0x2714, 0x2714}, {0x2716, 0x2716}, {0x271D, 0x271D}, {0x2721, 0x2721}, {0x2728, 0x2728}, {0x2733, 0x2734},
            {0x2744, 0x2744}, {0x2747, 0x2747}, {0x274C, 0x274C}, {0x274E, 0x274E}, {0x2753, 0x2755}, {0x2757, 0x2757},
            {0x2763, 0x2767}, {0x2795, 0x2797}, {0x27A1, 0x27A1}, {0x27B0, 0x27B0}, {0x27BF, 0x27BF}, {0x2934, 0x2935},
            {0x2B05, 0x2B07}, {0x2B1B, 0x2B1C}, {0x2B50, 0x2B50}, {0x2B55, 0x2B55}, {0x3030, 0x3030}, {0x303D, 0x303D},
            {0x3297, 0x3297}, {0x3299, 0x3299}, {0x1F000, 0x1F0FF}, {0x1F10D, 0x1F10F}, {0x1F12F, 0x1F12F},
            {0x1F16C, 0x1F171}, {0x1F17E, 0x1F17F}, {0x1F18E, 0x1F18E}, {0x1F191, 0x1F19A}, {0x1F1AD, 0x1F1FF},
            {0x1F201, 0x1F20F}, {0x1F21A, 0x1F21A}, {0x1F22F, 0x1F22F}, {0x1F232, 0x1F23A}, {0x1F23C, 0x1F23F},
            {0x1F249, 0x1F53D}, {0x1F546, 0x1F64F}, {0x1F680, 0x1F6FF}, {0x1F774, 0x1F77F}, {0x1F7D5, 0x1F7FF},
            {0x1F80C, 0x1F80F}, {0x1F848, 0x1F84F}, {0x1F85A, 0x1F85F}, {0x1F888, 0x1F88F}, {0x1F8AE, 0x1F8FF},
            {0x1F90C, 0x1F93A}, {0x1F93C, 0x1F945}, {0x1F947, 0x1FAFF}, {0x1FC00, 0x1FFFD}};

    /** The inks of a member's name (section 7): the tone of their key, the bubble's ink, the bubble's meta colour. */
    static final int INK_TONE = 0;
    static final int INK_INK = 1;
    static final int INK_META = 2;

    private TextFormat()
    {
    }

    /**
     * The ink of a member's name over a run or over a quote (section 7): somebody nobody here knows in the meta colour;
     * in a group with Colored names in groups off, the bubble's ink; else the tone of the key ("You" in tone-5). The
     * switch is about groups: a chat with a person keeps the tones of its quotes.
     */
    static int nameInk(final boolean group, final boolean coloredNames, final boolean nobody)
    {
        if (nobody)
        {
            return INK_META;
        }
        return group && !coloredNames ? INK_INK : INK_TONE;
    }

    /** What a choice draws of words, per UTF-16 unit of them. */
    static final class Shown
    {
        final String text;
        /** The styles of each unit (BOLD, ITALIC, ...). */
        final int[] styles;
        /** A unit not drawn: a mark under Hide the marks, or a line break next to a fence (section 4). */
        final boolean[] hidden;
        /** A unit of a quote line (section 3.8). */
        final boolean[] quote;

        Shown(final String text, final int[] styles, final boolean[] hidden, final boolean[] quote)
        {
            this.text = text;
            this.styles = styles;
            this.hidden = hidden;
            this.quote = quote;
        }

        /** Whether anything is styled, hidden or a quote line. */
        boolean any()
        {
            for (int i = 0; i < styles.length; i++)
            {
                if (styles[i] != 0 || hidden[i] || quote[i])
                {
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * What {@code mode} draws of {@code text}: its web addresses {@code links} (docs/LINKS.md section 16) and mentions
     * {@code mentions} as [start, end) in UTF-16 units; a link or a mention is never a mark. Off draws the quote lines
     * alone, and so do words longer than {@link #WORDS_MAX}.
     */
    static Shown shown(final String text, @Nullable final List<int[]> links, @Nullable final List<int[]> mentions,
                       final int mode)
    {
        final Cells cells = new Cells(text, links, mentions);
        if (mode != OFF && text.length() <= WORDS_MAX)
        {
            cells.format(mode == HIDE);
        }
        cells.markQuoteLines();
        final int n = text.length();
        final int[] styles = new int[n];
        final boolean[] hidden = new boolean[n];
        final boolean[] quote = new boolean[n];
        for (int c = 0; c < cells.count; c++)
        {
            final int end = c + 1 < cells.count ? cells.start[c + 1] : n;
            for (int u = cells.start[c]; u < end; u++)
            {
                styles[u] = cells.styles[c];
                hidden[u] = cells.hidden[c];
                quote[u] = cells.quote[c];
            }
        }
        return new Shown(text, styles, hidden, quote);
    }

    /** The words as a choice draws them, the hidden units left out. */
    static String drawn(final Shown shown)
    {
        final StringBuilder out = new StringBuilder(shown.text.length());
        for (int i = 0; i < shown.text.length(); i++)
        {
            if (!shown.hidden[i])
            {
                out.append(shown.text.charAt(i));
            }
        }
        return out.toString();
    }

    // ---- the reference ----

    /** The words one code point a cell, and what the formatting made of each. */
    private static final class Cells
    {
        final int count;
        final int[] cp;
        /** The UTF-16 offset of each cell. */
        final int[] start;
        final int[] link;
        final int[] mention;
        final int[] styles;
        /** The span a cell is a mark of, or -1; and whether it opens it. */
        final int[] span;
        final boolean[] literal;
        final boolean[] hidden;
        final boolean[] quote;

        Cells(final String text, @Nullable final List<int[]> links, @Nullable final List<int[]> mentions)
        {
            final int units = text.length();
            final int points = text.codePointCount(0, units);
            count = points;
            cp = new int[points];
            start = new int[points];
            link = new int[points];
            mention = new int[points];
            styles = new int[points];
            span = new int[points];
            literal = new boolean[points];
            hidden = new boolean[points];
            quote = new boolean[points];
            final int[] cellOfUnit = new int[units + 1];
            for (int i = 0, c = 0; i < units; c++)
            {
                final int p = text.codePointAt(i);
                cp[c] = p;
                start[c] = i;
                link[c] = -1;
                mention[c] = -1;
                span[c] = -1;
                for (int k = 0; k < Character.charCount(p); k++)
                {
                    cellOfUnit[i + k] = c;
                }
                i += Character.charCount(p);
            }
            cellOfUnit[units] = points;
            mark(links, link, cellOfUnit, units);
            mark(mentions, mention, cellOfUnit, units);
        }

        private static void mark(@Nullable final List<int[]> ranges, final int[] into, final int[] cellOfUnit,
                                 final int units)
        {
            if (ranges == null)
            {
                return;
            }
            for (int r = 0; r < ranges.size(); r++)
            {
                final int[] range = ranges.get(r);
                if (range == null || range.length < 2 || range[0] < 0 || range[1] > units || range[0] >= range[1])
                {
                    continue;
                }
                for (int c = cellOfUnit[range[0]]; c < cellOfUnit[range[1]]; c++)
                {
                    into[c] = r;
                }
            }
        }

        boolean isSpace(final int at)
        {
            return span[at] < 0 && isWhiteSpace(cp[at]);
        }

        boolean isMark(final int at, final int sign)
        {
            return cp[at] == sign && span[at] < 0 && !literal[at] && link[at] < 0 && mention[at] < 0;
        }

        boolean boundedBefore(final int at)
        {
            if (at == 0 || isSpace(at - 1))
            {
                return true;
            }
            return span[at - 1] < 0 && opens(cp[at - 1]);
        }

        boolean startsEmoji(final int at)
        {
            if (isEmoji(cp[at]))
            {
                return true;
            }
            if (KEYCAP_BASES.indexOf(cp[at]) < 0)
            {
                return false;
            }
            int after = at + 1;
            if (after < count && cp[after] == 0xFE0F)
            {
                after++;
            }
            return after < count && cp[after] == 0x20E3;
        }

        boolean boundedAfter(final int end)
        {
            if (end == count || isSpace(end))
            {
                return true;
            }
            return span[end] < 0 && (isPunctuation(cp[end]) || startsEmoji(end));
        }

        /** A span of one mark starting at {@code at} (section 3.2): its end, or -1. */
        int matchSingle(final int at, final int sign)
        {
            if (!isMark(at, sign) || !boundedBefore(at))
            {
                return -1;
            }
            if (at + 1 >= count || isSpace(at + 1))
            {
                return -1;
            }
            for (int k = at + 1; k < count; k++)
            {
                if (cp[k] == '\n')
                {
                    return -1;
                }
                if (isMark(k, sign))
                {
                    // The first mark after the opening one closes the span, or none does.
                    if (k == at + 1 || isSpace(k - 1) || !boundedAfter(k + 1))
                    {
                        return -1;
                    }
                    return k + 1;
                }
            }
            return -1;
        }

        /** A span of a doubled mark starting at {@code at} (section 3.3): its end, or -1. */
        int matchDouble(final int at, final int sign)
        {
            if (at + 1 >= count || !(isMark(at, sign) && isMark(at + 1, sign)))
            {
                return -1;
            }
            if (!boundedBefore(at) || at + 2 >= count || isSpace(at + 2))
            {
                return -1;
            }
            for (int k = at + 3; k < count - 1; k++)
            {
                if (cp[k - 1] == '\n')
                {
                    return -1;
                }
                if (isMark(k, sign) && isMark(k + 1, sign) && !isSpace(k - 1) && boundedAfter(k + 2))
                {
                    return k + 2;
                }
            }
            return -1;
        }

        /** A code block starting at {@code at} (section 3.5): its end, or -1. */
        int matchBlock(final int at)
        {
            if (at + 3 >= count || !(isMark(at, '`') && isMark(at + 1, '`') && isMark(at + 2, '`'))
                || !boundedBefore(at))
            {
                return -1;
            }
            if (cp[at + 3] == '`')
            {
                return -1;
            }
            int held = 0;
            for (int k = at + 4; k < count - 2; k++)
            {
                held += Character.charCount(cp[k - 1]);
                if (held > BLOCK_MAX)
                {
                    return -1;
                }
                if (isMark(k, '`') && isMark(k + 1, '`') && isMark(k + 2, '`') && cp[k - 1] != '`'
                    && boundedAfter(k + 3))
                {
                    return k + 3;
                }
            }
            return -1;
        }

        /** The span would hold one mark of a span found before and not the other (section 3.4). */
        boolean crosses(final int at, final int end, final int size)
        {
            final Map<Integer, Integer> sides = new HashMap<>();
            for (int k = at + size; k < end - size; k++)
            {
                if (span[k] >= 0)
                {
                    final int side = isOpen(k) ? 1 : 2;
                    final Integer seen = sides.get(span[k]);
                    sides.put(span[k], seen == null ? side : (seen | side));
                }
            }
            for (final int found : sides.values())
            {
                if (found != 3)
                {
                    return true;
                }
            }
            return false;
        }

        private boolean[] open = null;

        private boolean isOpen(final int k)
        {
            return open != null && open[k];
        }

        /** Finds the spans, mark by mark in the order of SIGNS, and styles what they hold. */
        void format(final boolean hide)
        {
            open = new boolean[count];
            int number = 0;
            for (int m = 0; m < SIGNS.length; m++)
            {
                final String sign = SIGNS[m];
                final int style = STYLES[m];
                final int size = sign.length();
                int at = 0;
                while (at < count)
                {
                    final int end;
                    if (size == 3)
                    {
                        end = matchBlock(at);
                    }
                    else if (size == 2)
                    {
                        end = matchDouble(at, sign.charAt(0));
                    }
                    else
                    {
                        end = matchSingle(at, sign.charAt(0));
                    }
                    if (end < 0)
                    {
                        at++;
                        continue;
                    }
                    if (!crosses(at, end, size))
                    {
                        for (int j = 0; j < size; j++)
                        {
                            span[at + j] = number;
                            open[at + j] = true;
                            span[end - 1 - j] = number;
                            open[end - 1 - j] = false;
                        }
                        for (int k = at; k < end; k++)
                        {
                            styles[k] |= style;
                            if (hide && (k < at + size || k >= end - size))
                            {
                                hidden[k] = true;
                            }
                        }
                        if (style == CODE)
                        {
                            for (int k = at + size; k < end - size; k++)
                            {
                                literal[k] = true;
                            }
                        }
                        if (size == 3 && hide)
                        {
                            boolean onlyBreaks = true;
                            for (int k = at + size; k < end - size; k++)
                            {
                                if (cp[k] != '\n')
                                {
                                    onlyBreaks = false;
                                    break;
                                }
                            }
                            if (!onlyBreaks)
                            {
                                // Section 4: the line breaks next to the fences go with them.
                                if (cp[at + size] == '\n')
                                {
                                    hidden[at + size] = true;
                                }
                                if (cp[end - size - 1] == '\n')
                                {
                                    hidden[end - size - 1] = true;
                                }
                            }
                        }
                        number++;
                    }
                    at = end;
                }
            }
        }

        /** Section 3.8: a line whose first character is a quote sign outside code is a quote line, whole. */
        void markQuoteLines()
        {
            int lineStart = 0;
            for (int index = 0; index <= count; index++)
            {
                if (index < count && cp[index] != '\n')
                {
                    continue;
                }
                if (lineStart < index && isQuoteSign(cp[lineStart]) && !literal[lineStart])
                {
                    for (int k = lineStart; k < index; k++)
                    {
                        quote[k] = true;
                    }
                }
                lineStart = index + 1;
            }
        }
    }

    static boolean isWhiteSpace(final int cp)
    {
        for (final int space : WHITE_SPACE)
        {
            if (space == cp)
            {
                return true;
            }
        }
        return false;
    }

    /** May stand right before an opening mark: Unicode's Ps and Pi, and the keyboard's two quotation marks. */
    static boolean opens(final int cp)
    {
        final int type = Character.getType(cp);
        return type == Character.START_PUNCTUATION || type == Character.INITIAL_QUOTE_PUNCTUATION || cp == '"'
               || cp == '\'';
    }

    /** May stand right after a closing mark: punctuation (Unicode's P categories), but the signs of the marks. */
    static boolean isPunctuation(final int cp)
    {
        if (MARK_SIGNS.indexOf(cp) >= 0)
        {
            return false;
        }
        switch (Character.getType(cp))
        {
            case Character.CONNECTOR_PUNCTUATION:
            case Character.DASH_PUNCTUATION:
            case Character.START_PUNCTUATION:
            case Character.END_PUNCTUATION:
            case Character.INITIAL_QUOTE_PUNCTUATION:
            case Character.FINAL_QUOTE_PUNCTUATION:
            case Character.OTHER_PUNCTUATION:
                return true;
            default:
                return false;
        }
    }

    static boolean isEmoji(final int cp)
    {
        for (final int[] range : EMOJI_RANGES)
        {
            if (cp >= range[0] && cp <= range[1])
            {
                return true;
            }
        }
        return false;
    }

    static boolean isQuoteSign(final int cp)
    {
        return cp == QUOTE_SIGNS[0] || cp == QUOTE_SIGNS[1];
    }
}
