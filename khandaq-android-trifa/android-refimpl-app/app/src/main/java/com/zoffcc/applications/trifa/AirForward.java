package com.zoffcc.applications.trifa;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (01.12.2026, #102): a forwarded message (design/DESIGN.md, "Bubbles: the conversation on every client",
 * Replies, forwards, reactions): its bubble says where it came from on a line of its own and shows the words after it.
 *
 * <p>The text travels, and is kept, copied and searched, with its header line in front: {@link #MARK} and the name as
 * Android writes it ("Amina", or "Amina", a middle dot and the group), or the mark and "Forwarded from Amina" in the
 * writer's language, as iOS and the desktop do. A message forwarded again from Android has one such line for each time.
 * Only what the bubble draws is worked out here. Pure Java, no Android runtime.
 */
final class AirForward
{
    /** Opens a header line; it travels, and every client looks for it (iOS MessageReplyHelper.forwardMark). */
    static final String MARK = "\u21AA ";
    /** Between a member and the group in Android's header (FavoritesChatHelper). */
    static final String DOT = " \u00B7 ";
    /** A line longer than this is words, not a header: no name and no group are as long. */
    static final int HEADER_MAX_CHARS = 512;
    /** A text shows at most this many header lines as such; what follows them stays words. */
    static final int MAX_HEADERS = 3;

    /** "Forwarded from " as iOS and the desktop write it before the name: English, Russian, Arabic (both), Chinese. */
    private static final String[] FROM = {
            "Forwarded from ",
            "\u041F\u0435\u0440\u0435\u0441\u043B\u0430\u043D\u043E \u043E\u0442 ",
            "\u0645\u0639\u0627\u062F \u062A\u0648\u062C\u064A\u0647\u0647\u0627 \u0645\u0646 ",
            "\u0623\u064F\u0639\u064A\u062F \u062A\u0648\u062C\u064A\u0647\u0647\u0627 \u0645\u0646 ",
            "\u8F6C\u53D1\u81EA",
    };
    /** "Forwarded", as iOS writes it when it has no name to give, in the same languages. */
    private static final String[] NOBODY = {
            "Forwarded",
            "\u041F\u0435\u0440\u0435\u0441\u043B\u0430\u043D\u043E",
            "\u0645\u0639\u0627\u062F \u062A\u0648\u062C\u064A\u0647\u0647\u0627",
            "\u5DF2\u8F6C\u53D1",
    };
    /** The app's own words for a person without a name, "Member #A1B2C3" (docs/NAMES.md 5.2): not cleaned as a name. */
    private static final Pattern FALLBACK = Pattern.compile(".+ #[0-9A-F]{6}");

    /** Whom the message came from, isolated and cleaned, the last forward first; "" for a header that names nobody. */
    final List<String> names;
    /** The words without the header. */
    final String words;

    private AirForward(final List<String> names, final String words)
    {
        this.names = Collections.unmodifiableList(names);
        this.words = words;
    }

    /** The forwarded message {@code text} is; null for any other, and for a header with no words after it. */
    @Nullable
    static AirForward of(@Nullable final String text)
    {
        if (text == null)
        {
            return null;
        }
        List<String> names = null;
        int at = 0;
        while (names == null || names.size() < MAX_HEADERS)
        {
            final int start = afterMark(text, at);
            final int end = start < 0 ? -1 : text.indexOf('\n', start);
            final String label = end < 0 || end - start > HEADER_MAX_CHARS ? "" : text.substring(start, end).trim();
            if (label.isEmpty())
            {
                break;
            }
            if (names == null)
            {
                names = new ArrayList<>(1);
            }
            names.add(nameIn(label));
            at = end + 1;
        }
        return names == null || isBlank(text, at) ? null : new AirForward(names, text.substring(at));
    }

    /** What an entry shows of {@code text}: without the header of a forwarded message, any other text as it is. */
    @Nullable
    static String words(@Nullable final String text)
    {
        final AirForward forward = of(text);
        return forward == null ? text : forward.words;
    }

    /** Where the words after the mark of a header line start, for the line at {@code at}; -1 for any other line. */
    private static int afterMark(final String text, final int at)
    {
        int from = at;
        while (from < text.length() && (text.charAt(from) == ' ' || text.charAt(from) == '\t'))
        {
            from++;
        }
        return text.startsWith(MARK, from) ? from + MARK.length() : -1;
    }

    /** Whom {@code label} names, as the app shows a name it did not write itself: "" for nobody. */
    private static String nameIn(final String label)
    {
        // Android's header has its names isolated already; here each is cleaned and isolated anew.
        String name = label.replace(String.valueOf(NameRules.FSI), "").replace(String.valueOf(NameRules.PDI), "");
        for (final String from : FROM)
        {
            if ((name + " ").startsWith(from))
            {
                name = name.length() > from.length() ? name.substring(from.length()).trim() : "";
                break;
            }
        }
        for (final String nobody : NOBODY)
        {
            if (name.equals(nobody))
            {
                return "";
            }
        }
        // What an old iOS wrote for a name it did not have.
        if (name.isEmpty() || "(null)".equals(name) || "null".equalsIgnoreCase(name))
        {
            return "";
        }
        final int dot = name.indexOf(DOT);
        final String person = personIn(dot < 0 ? name : name.substring(0, dot));
        final String group = dot >= 0 ? NameRules.sanitizeDisplayText(name.substring(dot + DOT.length()))
                                      : person.isEmpty() ? NameRules.sanitizeDisplayText(name) : "";
        if (person.isEmpty())
        {
            return group.isEmpty() ? "" : NameRules.isolate(group);
        }
        return group.isEmpty() ? NameRules.isolate(person) : NameRules.isolate(person) + DOT + NameRules.isolate(group);
    }

    private static String personIn(final String name)
    {
        return FALLBACK.matcher(name).matches() ? NameRules.sanitizeDisplayText(name)
                                                : NameRules.sanitizeIncomingName(name);
    }

    private static boolean isBlank(final String text, final int from)
    {
        for (int i = from; i < text.length(); i++)
        {
            if (!Character.isWhitespace(text.charAt(i)))
            {
                return false;
            }
        }
        return true;
    }
}
