package com.zoffcc.applications.trifa;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * KHANDAQ (task 27, docs/DESIGN-emoji.md): which emoji Khandaq never offers or draws, and which ones Settings > Hide
 * emoji of living beings takes away. A port of tools/emoji/emoji_reference.py over the tables generated from the rules
 * ({@link KhandaqEmojiTables}); KhandaqEmojiRulesTest checks it against every vector of tools/emoji/emoji_vectors.json.
 *
 * <p>Pure logic over code points, without Android. Never throws on any text.
 */
final class KhandaqEmojiRules
{
    enum Kind
    {
        REMOVED, LIVING, SHOWN
    }

    private static final int VS15 = 0xFE0E;
    private static final int VS16 = 0xFE0F;
    private static final int ZWJ = 0x200D;
    private static final int KEYCAP = 0x20E3;

    private KhandaqEmojiRules()
    {
    }

    // ---- the units of a text ----------------------------------------------------------------------------------------

    static boolean isSkinTone(final int point)
    {
        return point >= 0x1F3FB && point <= 0x1F3FF;
    }

    private static boolean isTag(final int point)
    {
        return point >= 0xE0020 && point <= 0xE007F;
    }

    private static boolean isRegionalIndicator(final int point)
    {
        return point >= 0x1F1E6 && point <= 0x1F1FF;
    }

    private static boolean isExtender(final int point)
    {
        return point == VS15 || point == VS16 || point == KEYCAP || isSkinTone(point) || isTag(point);
    }

    /**
     * U+00A9, U+00AE, U+203C to U+3299 without U+20D0 to U+20FF, and U+1F000 to U+1FAFF without the skin tones and the
     * regional indicators.
     */
    private static boolean isMember(final int point)
    {
        if (point == 0x00A9 || point == 0x00AE)
        {
            return true;
        }
        if (point >= 0x203C && point <= 0x3299)
        {
            return !(point >= 0x20D0 && point <= 0x20FF);
        }
        if (point >= 0x1F000 && point <= 0x1FAFF)
        {
            return !isSkinTone(point) && !isRegionalIndicator(point);
        }
        return false;
    }

    private static boolean isKeycapBase(final int point)
    {
        return (point >= '0' && point <= '9') || point == '#' || point == '*';
    }

    private static int skipExtenders(final int[] points, int position)
    {
        while (position < points.length && isExtender(points[position]))
        {
            position++;
        }
        return position;
    }

    /** The emoji units of the code points: the start and the end (exclusive) of each, in code points, in order. */
    static List<int[]> units(final int[] points)
    {
        final List<int[]> out = new ArrayList<>();
        int position = 0;
        while (position < points.length)
        {
            final int point = points[position];
            if (isRegionalIndicator(point))
            {
                int end = position + 1;
                if (end < points.length && isRegionalIndicator(points[end]))
                {
                    end++;
                }
                end = skipExtenders(points, end);
                out.add(new int[]{position, end});
                position = end;
                continue;
            }
            if (isKeycapBase(point))
            {
                int end = position + 1;
                if (end < points.length && (points[end] == VS15 || points[end] == VS16))
                {
                    end++;
                }
                if (end < points.length && points[end] == KEYCAP)
                {
                    out.add(new int[]{position, end + 1});
                    position = end + 1;
                    continue;
                }
                position++;
                continue;
            }
            if (isMember(point) || isSkinTone(point))
            {
                int end = skipExtenders(points, position + 1);
                while (end + 1 < points.length && points[end] == ZWJ && isMember(points[end + 1]))
                {
                    end = skipExtenders(points, end + 2);
                }
                out.add(new int[]{position, end});
                position = end;
                continue;
            }
            position++;
        }
        return out;
    }

    /** The units of a text, each as its text. */
    static List<String> unitsOf(final String text)
    {
        final int[] points = text.codePoints().toArray();
        final List<String> out = new ArrayList<>();
        for (final int[] unit : units(points))
        {
            out.add(new String(points, unit[0], unit[1] - unit[0]));
        }
        return out;
    }

    // ---- classes ----------------------------------------------------------------------------------------------------

    private static boolean inRanges(final int point, final int[] ranges)
    {
        int low = 0;
        int high = ranges.length / 2 - 1;
        while (low <= high)
        {
            final int middle = (low + high) >>> 1;
            if (point < ranges[2 * middle])
            {
                high = middle - 1;
            }
            else if (point > ranges[2 * middle + 1])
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

    private static boolean contains(final int[] haystack, final int[] needle)
    {
        outer:
        for (int start = 0; start + needle.length <= haystack.length; start++)
        {
            for (int k = 0; k < needle.length; k++)
            {
                if (haystack[start + k] != needle[k])
                {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }

    /** The unit (points from start to end) without U+FE0E, U+FE0F and the skin tones. */
    static int[] bare(final int[] points, final int start, final int end)
    {
        final int[] out = new int[end - start];
        int length = 0;
        for (int k = start; k < end; k++)
        {
            final int point = points[k];
            if (point != VS15 && point != VS16 && !isSkinTone(point))
            {
                out[length++] = point;
            }
        }
        return Arrays.copyOf(out, length);
    }

    private static boolean anyInRanges(final int[] plain, final int[] ranges)
    {
        for (final int point : plain)
        {
            if (inRanges(point, ranges))
            {
                return true;
            }
        }
        return false;
    }

    private static boolean containsAny(final int[] plain, final int[][] sequences)
    {
        for (final int[] sequence : sequences)
        {
            if (contains(plain, sequence))
            {
                return true;
            }
        }
        return false;
    }

    static Kind classify(final int[] points, final int start, final int end)
    {
        final int[] plain = bare(points, start, end);
        if (anyInRanges(plain, KhandaqEmojiTables.REMOVED_RANGES)
            || containsAny(plain, KhandaqEmojiTables.REMOVED_SEQUENCES))
        {
            return Kind.REMOVED;
        }
        if (anyInRanges(plain, KhandaqEmojiTables.LIVING_RANGES)
            || containsAny(plain, KhandaqEmojiTables.LIVING_SEQUENCES))
        {
            return Kind.LIVING;
        }
        return Kind.SHOWN;
    }

    static Kind classify(final String unit)
    {
        final int[] points = unit.codePoints().toArray();
        return classify(points, 0, points.length);
    }

    private static boolean hidden(final int[] points, final int[] unit, final boolean hideLiving)
    {
        final Kind kind = classify(points, unit[0], unit[1]);
        return kind == Kind.REMOVED || (hideLiving && kind == Kind.LIVING);
    }

    // ---- what is offered, drawn and typed ---------------------------------------------------------------------------

    /** Whether a picker, the quick reactions or a reaction of ours may offer or use the item. */
    static boolean offered(final String item, final boolean hideLiving)
    {
        if (item == null)
        {
            return false;
        }
        final int[] points = item.codePoints().toArray();
        for (final int[] unit : units(points))
        {
            if (hidden(points, unit, hideLiving))
            {
                return false;
            }
        }
        return true;
    }

    /** Whether no code point of the text can start or be an emoji: nothing below U+00A9 is one, but a keycap. */
    private static boolean plain(final CharSequence text)
    {
        for (int k = 0; k < text.length(); k++)
        {
            if (text.charAt(k) >= 0xA9)
            {
                return false;
            }
        }
        return true;
    }

    /**
     * What of a text is not drawn ({@link #drawn}, joinSpaces) or not kept ({@link #typed}): each hidden unit, and with
     * joinSpaces the spaces it takes with it, as ranges in chars (UTF-16 indexes), merged, in order.
     */
    static List<int[]> leftOutRanges(final CharSequence text, final boolean hideLiving, final boolean joinSpaces)
    {
        final List<int[]> out = new ArrayList<>();
        if (text == null || plain(text))
        {
            return out;
        }
        final int[] points = text.toString().codePoints().toArray();
        final List<int[]> left = new ArrayList<>(); // in code points
        int position = 0;
        for (final int[] unit : units(points))
        {
            if (!hidden(points, unit, hideLiving))
            {
                continue;
            }
            final int[] run = leaveOut(left, unit[0], unit[1]);
            position = unit[1];
            if (!joinSpaces)
            {
                continue;
            }
            // Everything from run[0] on is left out, so the code point kept last is the one before it.
            final int lastKept = run[0] - 1;
            final boolean nothingKept = lastKept < 0;
            if ((nothingKept || points[lastKept] == ' ' || points[lastKept] == '\n') && position < points.length
                && points[position] == ' ')
            {
                run[1] = position + 1;
                position++;
            }
            else if ((position == points.length || points[position] == '\n') && !nothingKept
                     && points[lastKept] == ' ')
            {
                run[0] = lastKept;
                if (left.size() > 1 && left.get(left.size() - 2)[1] == run[0])
                {
                    left.get(left.size() - 2)[1] = run[1];
                    left.remove(left.size() - 1);
                }
            }
        }
        final int[] chars = new int[points.length + 1];
        for (int k = 0; k < points.length; k++)
        {
            chars[k + 1] = chars[k] + Character.charCount(points[k]);
        }
        for (final int[] run : left)
        {
            out.add(new int[]{chars[run[0]], chars[run[1]]});
        }
        return out;
    }

    /** Adds [start, end) to the runs left out, joined to the last run when they touch; returns the run that holds it. */
    private static int[] leaveOut(final List<int[]> left, final int start, final int end)
    {
        if (!left.isEmpty() && left.get(left.size() - 1)[1] == start)
        {
            final int[] last = left.get(left.size() - 1);
            last[1] = end;
            return last;
        }
        final int[] run = {start, end};
        left.add(run);
        return run;
    }

    private static String without(final CharSequence text, final List<int[]> ranges)
    {
        if (ranges.isEmpty())
        {
            return text.toString();
        }
        final StringBuilder out = new StringBuilder(text.length());
        int position = 0;
        for (final int[] range : ranges)
        {
            out.append(text, position, range[0]);
            position = range[1];
        }
        out.append(text, position, text.length());
        return out.toString();
    }

    /** The text as it is drawn: the hidden units left out whole, the spaces around them joined. */
    static String drawn(final CharSequence text, final boolean hideLiving)
    {
        if (text == null)
        {
            return "";
        }
        return without(text, leftOutRanges(text, hideLiving, true));
    }

    /** Unicode White_Space, and the invisible characters that are left when the units around them go. */
    private static boolean isBlankPoint(final int point)
    {
        switch (point)
        {
            case 0x0009: case 0x000A: case 0x000B: case 0x000C: case 0x000D: case 0x0020: case 0x0085: case 0x00A0:
            case 0x1680: case 0x2028: case 0x2029: case 0x202F: case 0x205F: case 0x2060: case 0x3000: case VS15:
            case VS16: case 0xFEFF:
                return true;
            default:
                return point >= 0x2000 && point <= 0x200D;
        }
    }

    static boolean isBlank(final CharSequence text)
    {
        return text.codePoints().allMatch(KhandaqEmojiRules::isBlankPoint);
    }

    /** Whether a message shows "Emoji hidden": it had something visible, and nothing visible is left once drawn. */
    static boolean hiddenNote(final CharSequence text, final boolean hideLiving)
    {
        return text != null && !isBlank(text) && isBlank(drawn(text, hideLiving));
    }

    /** The text as the composer keeps it and as Khandaq sends, copies or forwards it: without its removed units. */
    static String typed(final CharSequence text)
    {
        if (text == null)
        {
            return "";
        }
        return without(text, leftOutRanges(text, false, false));
    }

    static List<String> quickReactions(final boolean hideLiving)
    {
        final List<String> out = new ArrayList<>();
        for (final int[] emoji : KhandaqEmojiTables.QUICK_REACTIONS)
        {
            final String text = new String(emoji, 0, emoji.length);
            if (offered(text, hideLiving))
            {
                out.add(text);
            }
        }
        return out;
    }
}
