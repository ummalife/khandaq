package com.zoffcc.applications.trifa;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * KHANDAQ (links in the words, 0.2.99): where a web address in the words of a message starts and ends, for the bubble
 * (EmojiTextViewLinks), as docs/LINKS.md section 16 says and tools/links/url_end_vectors.json holds. The pattern of
 * the library wanted one of a few signs after an address and, when another one followed it, gave the address up to
 * the last of them instead: "https://example.com/page!" was shown, and opened, as "https://example". Pure Java, no
 * Android runtime.
 */
public final class WebAddress
{
    /**
     * An address starts at the start of the text or after anything but a letter, a mark, a digit or a connector:
     * white space, a quotation mark, a bracket, a sign, an emoji ("see,https://", "1)https://", "\u00abhttps://").
     * "lookhttps://" and "2https://" start none. The classes are named one by one, here and below: the library's
     * "white space" and "word character" are Unicode on Android and only ASCII in the tests.
     */
    private static final Pattern START =
            Pattern.compile("(?:^|[^\\p{L}\\p{M}\\p{N}\\p{Pc}])(https?://|www\\.|pic\\.)");
    /**
     * What an address is made of, the signs of the library's pattern. Anything else ends it: a quotation mark, an
     * ellipsis, a dash, an emoji, an Arabic or a Chinese comma.
     */
    private static final Pattern RUN = Pattern.compile("[\\p{L}\\p{M}\\p{N}\\p{Pc}\u200c\u200d"
                                                       + "\\-;/?:@&=+$|.!~*'()\\[\\]%#,\u263a]+");
    /** The signs of RUN an address does not end in: at its end they are the sentence's. */
    static final String ENDING = ".,:;!?'*|\u263a";
    /** What is left after the scheme, or after "www.", is at least this long, as before. */
    private static final int MIN_REST = 2;

    private WebAddress()
    {
    }

    /** The web addresses of {@code text} in the order they stand, each as {start, end}. */
    public static List<int[]> find(final CharSequence text)
    {
        final List<int[]> found = new ArrayList<>();
        final Matcher start = START.matcher(text);
        int at = 0;
        while (at <= text.length() && start.find(at))
        {
            final int end = endOf(text, start.start(1));
            if (end - start.end(1) >= MIN_REST)
            {
                found.add(new int[]{start.start(1), end});
                at = end;
            }
            else
            {
                at = start.end(1);
            }
        }
        return found;
    }

    /**
     * Where the address of {@code text} that starts at {@code start} ends: before the signs of the sentence after it.
     * A closing bracket at its end stays when the address opened it ("Halal_(food)"), else it closes the sentence's.
     */
    static int endOf(final CharSequence text, final int start)
    {
        final Matcher run = RUN.matcher(text).region(start, text.length());
        int end = run.lookingAt() ? run.end() : start;
        int round = 0;
        int square = 0;
        for (int i = start; i < end; i++)
        {
            round += depth(text.charAt(i), '(', ')');
            square += depth(text.charAt(i), '[', ']');
        }
        while (end > start)
        {
            final char last = text.charAt(end - 1);
            final boolean unpaired = last == '(' || last == '[' || (last == ')' && round < 0)
                                     || (last == ']' && square < 0);
            if (!unpaired && ENDING.indexOf(last) < 0)
            {
                break;
            }
            round -= depth(last, '(', ')');
            square -= depth(last, '[', ']');
            end--;
        }
        return end;
    }

    private static int depth(final char c, final char open, final char close)
    {
        return c == open ? 1 : c == close ? -1 : 0;
    }
}
