package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * KHANDAQ (MSG-13, inbox #114, docs/CHAT-SEARCH.md sections 2 and 4): what a search in a conversation finds, the same on
 * every client: the query is what was typed without the white space at its ends; the words and the query are compared
 * folded by Unicode's simple case folding (ChatSearchFolding), code unit for code unit, no normalization; the places
 * of the query are found from the start, each after the end of the one before; the steps go through the messages found,
 * the newest first, and the counter counts from the newest. Nothing here knows a message or a view.
 */
public final class ChatSearch
{
    /** Unicode's White_Space (the vectors' whiteSpace): what the ends of a query lose. */
    private static final int[] WHITE_SPACE = {
            0x0009, 0x000A, 0x000B, 0x000C, 0x000D, 0x0020, 0x0085, 0x00A0, 0x1680, 0x2000, 0x2001, 0x2002, 0x2003,
            0x2004, 0x2005, 0x2006, 0x2007, 0x2008, 0x2009, 0x200A, 0x2028, 0x2029, 0x202F, 0x205F, 0x3000};

    private ChatSearch()
    {
    }

    /** Whether the code point is one of Unicode's White_Space. */
    static boolean isWhiteSpace(final int point)
    {
        return java.util.Arrays.binarySearch(WHITE_SPACE, point) >= 0;
    }

    /** Section 2 rule 1: what was typed without the white space at its ends; null when nothing is left of it. */
    @Nullable
    public static String query(@Nullable final CharSequence typed)
    {
        if (typed == null)
        {
            return null;
        }
        final String text = typed.toString();
        int start = 0;
        int end = text.length();
        while (start < end)
        {
            final int point = text.codePointAt(start);
            if (!isWhiteSpace(point))
            {
                break;
            }
            start += Character.charCount(point);
        }
        while (end > start)
        {
            final int point = text.codePointBefore(end);
            if (!isWhiteSpace(point))
            {
                break;
            }
            end -= Character.charCount(point);
        }
        return start < end ? text.substring(start, end) : null;
    }

    /**
     * Sections 2 and 5: the places of what was typed in {@code words}, each {start, length} in UTF-16 code units of the
     * words, found from the start, each after the end of the one before; null when the query looks for nothing.
     */
    @Nullable
    public static List<int[]> places(@Nullable final CharSequence typed, @Nullable final CharSequence words)
    {
        final String query = query(typed);
        if (query == null)
        {
            return null;
        }
        return placesOfFolded(ChatSearchFolding.fold(query), words == null ? "" : ChatSearchFolding.fold(words));
    }

    /** The places of a folded query in folded words: folding keeps every length, so they are the places in the words. */
    static List<int[]> placesOfFolded(final String foldedQuery, final String foldedWords)
    {
        final List<int[]> found = new ArrayList<>();
        int at = 0;
        while (at <= foldedWords.length() - foldedQuery.length())
        {
            final int place = foldedWords.indexOf(foldedQuery, at);
            if (place < 0)
            {
                break;
            }
            found.add(new int[]{place, foldedQuery.length()});
            at = place + foldedQuery.length();
        }
        return found;
    }

    /**
     * Section 4: the messages the query finds among {@code foldedWords}, the words of every message of a conversation
     * folded (ChatSearchFolding.fold), in the order they are given, null for one that is never found (a line of the
     * service); the indices of those found, in that order. Null when the query looks for nothing or {@code cancelled}
     * says so on the way.
     */
    @Nullable
    static int[] found(final List<String> foldedWords, @Nullable final CharSequence typed,
                       final BooleanSupplier cancelled)
    {
        final String query = query(typed);
        if (query == null)
        {
            return null;
        }
        final String needle = ChatSearchFolding.fold(query);
        final int[] hits = new int[foldedWords.size()];
        int count = 0;
        for (int i = 0; i < foldedWords.size(); i++)
        {
            if (((i & 0xFF) == 0) && cancelled.getAsBoolean())
            {
                return null;
            }
            final String words = foldedWords.get(i);
            if ((words != null) && words.contains(needle))
            {
                hits[count++] = i;
            }
        }
        if (cancelled.getAsBoolean())
        {
            return null;
        }
        return java.util.Arrays.copyOf(hits, count);
    }

    /**
     * Section 4: where the steps through the messages found stand. The first step is the newest; up goes to an older
     * one and stands still at the oldest, down to a newer one and stands still at the newest.
     */
    static final class Steps
    {
        /** The messages found. */
        final int count;
        /** The place among them, counted from the newest (0), of the one the steps stand at; -1 while none is. */
        final int current;
        /** Whether a query looks for something; a search that looks for nothing says nothing. */
        final boolean looks;

        /** The steps of a search that looks for nothing: no counter, nowhere to step. */
        static final Steps NONE = new Steps(0, -1, false);

        private Steps(final int count, final int current, final boolean looks)
        {
            this.count = count;
            this.current = current;
            this.looks = looks;
        }

        /** The steps of {@code count} messages found, standing at the newest. */
        static Steps found(final int count)
        {
            return count > 0 ? new Steps(count, 0, true) : new Steps(0, -1, true);
        }

        /** The steps of {@code count} messages found, standing at {@code current} counted from the newest. */
        static Steps at(final int count, final int current)
        {
            if (count <= 0)
            {
                return new Steps(0, -1, true);
            }
            return new Steps(count, Math.max(0, Math.min(count - 1, current)), true);
        }

        /** One step up, to an older message; this one at the oldest. */
        Steps older()
        {
            return canGoOlder() ? new Steps(count, current + 1, true) : this;
        }

        /** One step down, to a newer message; this one at the newest. */
        Steps newer()
        {
            return canGoNewer() ? new Steps(count, current - 1, true) : this;
        }

        boolean canGoOlder()
        {
            return (current >= 0) && (current + 1 < count);
        }

        boolean canGoNewer()
        {
            return current > 0;
        }

        /** Whether the query found nothing: Nothing found, at once, in place of the counter. */
        boolean nothing()
        {
            return looks && (count == 0);
        }
    }
}
