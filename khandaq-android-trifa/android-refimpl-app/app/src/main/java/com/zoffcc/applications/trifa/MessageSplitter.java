package com.zoffcc.applications.trifa;

import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * KHANDAQ (QA live, F13): a text longer than one Tox message goes as several messages when the friend's
 * app does not put chunks back together (iOS, the desktop, other Tox clients) or the friend is offline.
 * Before, it went as one message cut at the limit, and its end was lost. Each part holds at most maxBytes
 * of UTF-8, which is what toxcore checks: the JNI layer sends String.getBytes in UTF-8.
 *
 * The cut is where the desktop's splitMessage makes it: at the last line break that fits, else at the
 * last space, else after the last whole character. Whole means a grapheme cluster: an emoji with its skin
 * tone, a ZWJ family, a flag, a letter with its accents stay in one part where a part has room for them,
 * and a surrogate pair is never split. The white space at a cut goes, so no part starts or ends with an
 * empty line or a space; the indent of the line after a line break stays, unless it would cost a whole
 * character. The first headChars chars (the reply header) stay in the first part. Pure Java, no Android
 * runtime.
 */
final class MessageSplitter
{
    private static final int ZERO_WIDTH_JOINER = 0x200D;

    /**
     * How far apart the sent times of the parts are. A wake push finds its message by sent time, in a
     * window that reaches PUSH_URL_TRIGGER_GET_MESSAGE_FOR_delta_ms_prev back and takes the earliest row
     * (HelperMessage.outgoing_message_for_wake). Parts a millisecond apart would all find the first part, and
     * the wake of the newest text that waits would carry the preview of another.
     * KHANDAQ (0.2.56): a second, not a tenth of one. Each send and resend stamps a part for msgV3 with the
     * whole seconds of its sent time, and the iPhone sorts by them: up to ten parts had one stamp and showed
     * in any order there (DirectTextStamps).
     */
    static final long PART_GAP_MS = 1000L;

    /**
     * KHANDAQ (task 50, docs/LONG-TEXTS.md section 2): one message holds at most this many UTF-16 code units of words,
     * as String.length() counts them; the head of a text (a reply's header, a forward's header lines) is not counted
     * and stays in the first message.
     */
    static final int TEXT_LIMIT_CHARS = 4096;

    /**
     * KHANDAQ (task 50, docs/LONG-TEXTS.md 7.2): a part of a message of a group that starts at the byte a ends past
     * a + GROUP_PART_FLOOR: it is never cut shorter than 1030 bytes for a better place.
     */
    static final int GROUP_PART_FLOOR = 1029;

    private static final int[] TEXT_STOPS = {0x0021, 0x002E, 0x003F, 0x061F, 0x06D4, 0x0964, 0x0965, 0x2026};
    private static final int[] TEXT_FULL_STOPS = {0x3002, 0xFF01, 0xFF1F, 0xFF61};
    private static final int[] TEXT_CLOSERS = {0x0022, 0x0027, 0x0029, 0x005D, 0x007D, 0x00BB, 0x2019, 0x201D, 0x3009,
                                               0x300B, 0x300D, 0x300F, 0x3011, 0xFF09, 0xFF3D, 0xFF5D};

    private MessageSplitter()
    {
    }

    /** The sent time of part index of a text whose first part is sent at firstSentMs. */
    static long partSentTimestamp(final long firstSentMs, final int index)
    {
        return firstSentMs + index * PART_GAP_MS;
    }

    /**
     * KHANDAQ (0.2.56): whether part index of a text of count parts wakes a friend who is offline. Only the
     * last one does. KHANDAQ (NOT-03, docs/WAKE.md W4): the wakes are one schedule per contact now (WakeService),
     * counted from the newest text that waits, so the parts no longer multiply them; what follows is why this
     * came first. Each part used to ask the relay twice when it was sent (the send wrapper, then the
     * activity), and again at every step of resend_push_for_v3_messages. The relay takes
     * PUSH_RATE_LIMIT_PER_MIN wakes a minute from one address (120 unless set), so a text of about 60 parts
     * got 429s, and PushBackoffPolicy then held back every wake to that friend, a call's too, for a minute
     * and longer. The last part leaves last, so its wakes go on until the whole text has arrived; the other
     * parts start with their wakes spent (TrifaToxService.PUSH_WAKE_MAX_ATTEMPTS). Rows that wait in the
     * queue take one wake a round for all of a friend's rows (resend_unsent_text_messages).
     */
    static boolean partWakes(final int index, final int count)
    {
        return index >= count - 1;
    }

    /** The parts text goes as, in order: one when it fits, none when it is empty. */
    static List<String> split(final String text, final int headChars, final int maxBytes)
    {
        final List<int[]> ranges = ranges(text, headChars, maxBytes);
        final List<String> parts = new ArrayList<>(ranges.size());
        for (final int[] range : ranges)
        {
            parts.add(text.substring(range[0], range[1]));
        }
        return parts;
    }

    /**
     * KHANDAQ (0.2.56): the parts a waiting direct text goes as when one message cannot carry it and chunks
     * cannot either (TrifaToxService.resend_unsent_text_messages): the reply header that opens it stays in
     * the first part, as when the text was new. One part, the text itself, when it fits.
     */
    static List<String> splitWaitingText(final String text)
    {
        final String body = text == null ? null : MessageReplyHelper.parse(text).bodyText;
        final int headChars = body != null && !body.isEmpty() && text.endsWith(body)
                              ? text.length() - body.length() : 0;
        return split(text, headChars, ToxVars.TOX_MSGV3_MAX_MESSAGE_LENGTH);
    }

    /** Where each part of {@link #split} lies in text, as {start, end}. */
    static List<int[]> ranges(final String text, final int headChars, final int maxBytes)
    {
        if (maxBytes < 4)
        {
            throw new IllegalArgumentException("maxBytes " + maxBytes + " is less than one code point");
        }
        final List<int[]> ranges = new ArrayList<>();
        if (text == null || text.isEmpty())
        {
            return ranges;
        }
        final int length = text.length();
        if (AirUtf8Limit.utf8Length(text, 0, length) <= maxBytes)
        {
            ranges.add(new int[]{0, length});
            return ranges;
        }
        // A head that leaves the first part no room is split as the rest is: the text matters more.
        final int head = headChars > 0 && headChars < length
                         && AirUtf8Limit.utf8Length(text, 0, headChars) < maxBytes ? headChars : 0;
        BreakIterator clusters = null;
        int start = 0;
        while (start < length)
        {
            final int end = start + AirUtf8Limit.fittingChars(text, start, maxBytes);
            if (end >= length)
            {
                ranges.add(new int[]{start, length});
                break;
            }
            final int from = Math.max(start, head);
            final int content = firstNonSpace(text, from, end);
            if (content < 0)
            {
                // White space alone fills the room after the head: it goes, and the head goes on its own.
                addHead(ranges, text, start, from);
                start = skipSpace(text, end);
                continue;
            }
            int cut = lastSpace(text, content, end, true);
            if (cut < 0)
            {
                cut = lastSpace(text, content, end, false);
            }
            if (cut >= 0)
            {
                ranges.add(new int[]{start, trimEnd(text, start, cut)});
                start = nextStart(text, cut);
                continue;
            }
            if (clusters == null)
            {
                clusters = BreakIterator.getCharacterInstance(Locale.ROOT);
                clusters.setText(text);
            }
            cut = lastWholeCharacter(text, clusters, from, content, end);
            if (cut >= 0)
            {
                ranges.add(new int[]{start, cut});
                start = cut;
            }
            else if (content > start)
            {
                // The first character does not fit beside the head or the indent before it: the head goes
                // on its own, the indent goes, and the character opens the next part.
                addHead(ranges, text, start, from);
                start = content;
            }
            else
            {
                // One character longer than a message: it is cut between two code points.
                ranges.add(new int[]{start, end});
                start = end;
            }
        }
        return ranges;
    }

    /**
     * KHANDAQ (task 50, docs/LONG-TEXTS.md 2.1): where each message of text lies, as {start, end}: none for an empty
     * text, one while its words hold at most limitChars UTF-16 code units, else each cut at the last paragraph, else
     * right after the last sentence, else at the last space in the second half of its room, else between the last two
     * whole characters that fit. The first headChars chars stay in the first message and are not counted. White space
     * at a cut goes, and no message opens with a code point that belongs to the one before it.
     * tools/long-texts/build_long_text_vectors.py is the same rule; LongTextVectorsTest holds the two together.
     */
    static List<int[]> textRanges(final String text, final int headChars, final int limitChars)
    {
        if (limitChars < 2)
        {
            throw new IllegalArgumentException("limitChars " + limitChars + " cannot hold a surrogate pair");
        }
        final List<int[]> ranges = new ArrayList<>();
        if (text == null || text.isEmpty())
        {
            return ranges;
        }
        final int length = text.length();
        final BreakIterator[] clusters = new BreakIterator[1];
        int start = 0;
        int counted = Math.max(0, Math.min(headChars, length));
        while (true)
        {
            if (length - counted <= limitChars)
            {
                ranges.add(new int[]{start, length});
                return ranges;
            }
            final int[] cut = bestTextCut(text, counted, limitChars, clusters);
            ranges.add(new int[]{start, cut[0]});
            if (cut[1] >= length)
            {
                return ranges;
            }
            start = cut[1];
            counted = cut[1];
        }
    }

    /**
     * KHANDAQ (task 50, docs/LONG-TEXTS.md 4.1): the rows a text to a person is written as, in order. Each message of
     * textRanges is one row when it fits one Tox message (maxBytes of UTF-8) or when {@code whole} lets it go whole in
     * chunks; any other goes in parts of up to maxBytes (ranges), the head in the first part of the first message.
     */
    static List<int[]> rowRanges(final String text, final int headChars, final int maxBytes, final Whole whole)
    {
        final List<int[]> rows = new ArrayList<>();
        final List<int[]> messages = textRanges(text, headChars, TEXT_LIMIT_CHARS);
        for (int i = 0; i < messages.size(); i++)
        {
            final int start = messages.get(i)[0];
            final int end = messages.get(i)[1];
            final String message = text.substring(start, end);
            if (AirUtf8Limit.utf8Length(text, start, end) <= maxBytes || whole.goesWhole(message))
            {
                rows.add(new int[]{start, end});
                continue;
            }
            for (final int[] part : ranges(message, (i == 0) ? headChars : 0, maxBytes))
            {
                rows.add(new int[]{start + part[0], start + part[1]});
            }
        }
        return rows;
    }

    /** KHANDAQ (task 50): whether a message longer than one Tox message may go whole, in chunks (rowRanges). */
    interface Whole
    {
        boolean goesWhole(String message);
    }

    /**
     * KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1): one message of a text to a group, from start to end in chars of the
     * text, and its parts, {start, end} in chars of the text too: one part when it fits one message of the group.
     */
    static final class GroupCut
    {
        final int start;
        final int end;
        final List<int[]> parts;

        GroupCut(final int start, final int end, final List<int[]> parts)
        {
            this.start = start;
            this.end = end;
            this.parts = parts;
        }
    }

    /**
     * KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1): the messages a text to a group goes as, by section 2 (textRanges: 4096
     * units each, its head not counted), each in parts of at most room bytes (groupPartRanges), the head in the first
     * part of the first. room is what one message of the group holds: 1372 bytes, less the block of a topic.
     * tools/long-texts/build_long_text_vectors.py (group_messages) is the same rule; LongTextVectorsTest holds the two
     * together.
     */
    static List<GroupCut> groupMessages(final String text, final int headChars, final int room)
    {
        final List<GroupCut> out = new ArrayList<>();
        final List<int[]> messages = textRanges(text, headChars, TEXT_LIMIT_CHARS);
        for (int i = 0; i < messages.size(); i++)
        {
            final int start = messages.get(i)[0];
            final int end = messages.get(i)[1];
            final List<int[]> parts = new ArrayList<>();
            for (final int[] part : groupPartRanges(text.substring(start, end), (i == 0) ? headChars : 0, room))
            {
                parts.add(new int[]{start + part[0], start + part[1]});
            }
            out.add(new GroupCut(start, end, parts));
        }
        return out;
    }

    /**
     * KHANDAQ (task 50, docs/LONG-TEXTS.md 7.2): where each part of one message of a group lies in it, {start, end} in
     * chars. The message is one part while it holds at most room bytes. Else a part that starts at the byte a ends at
     * the last place q between two code points with a + GROUP_PART_FLOOR < q <= a + room, past the head in the first
     * part, of the first kind that has one: the end of a run of white space with a line break in it, the end of a run
     * of white space, a place between two whole characters, any place; with none, the first part is the head alone.
     * The white space of a cut ends the part before it, so the parts put together are the message. The first headChars
     * chars, the head, stay whole in the first part when they hold fewer than room bytes; a longer head is cut as the
     * words are. The bytes are those toxcore gets from the native layer (AirUtf8Limit.nativeLength): UTF-8, but for
     * U+0000 and a lone surrogate, which the contract's texts never hold.
     */
    static List<int[]> groupPartRanges(final String message, final int headChars, final int room)
    {
        if (room <= GROUP_PART_FLOOR + 4)
        {
            throw new IllegalArgumentException("room " + room + " leaves a part no place to end");
        }
        final List<int[]> parts = new ArrayList<>();
        if (message == null || message.isEmpty())
        {
            return parts;
        }
        final int length = message.length();
        // The byte where each code point starts, by its first char; -1 at the second char of a surrogate pair.
        final int[] byteAt = new int[length + 1];
        int bytes = 0;
        for (int i = 0; i < length; )
        {
            final int codePoint = message.codePointAt(i);
            final int chars = Character.charCount(codePoint);
            byteAt[i] = bytes;
            if (chars == 2)
            {
                byteAt[i + 1] = -1;
            }
            bytes += nativeBytes(codePoint);
            i += chars;
        }
        byteAt[length] = bytes;
        if (bytes <= room)
        {
            parts.add(new int[]{0, length});
            return parts;
        }
        int head = Math.max(0, Math.min(headChars, length));
        while (head > 0 && byteAt[head] < 0)
        {
            head--;
        }
        if (byteAt[head] >= room)
        {
            // A head that leaves the first part no room is cut as the words are (7.1).
            head = 0;
        }
        final BreakIterator[] clusters = new BreakIterator[1];
        int start = 0;
        while (bytes - byteAt[start] > room)
        {
            final int end = groupPartEnd(message, byteAt, start, (start == 0) ? head : 0, room, clusters);
            parts.add(new int[]{start, end});
            start = end;
        }
        parts.add(new int[]{start, length});
        return parts;
    }

    /**
     * Where the part of a group's message that starts at the char a ends (docs/LONG-TEXTS.md 7.2); head is the chars
     * of the head the part holds whole, 0 for none, and byteAt the byte of each place (groupPartRanges).
     */
    private static int groupPartEnd(final String text, final int[] byteAt, final int a, final int head, final int room,
                                    final BreakIterator[] clusters)
    {
        final int low = Math.max(byteAt[a] + GROUP_PART_FLOOR, byteAt[head]);
        final int high = byteAt[a] + room;
        // The last place of the window, low < byte <= high; the text goes on past it.
        int top = a;
        for (int q = a; q < text.length(); )
        {
            q += Character.charCount(text.codePointAt(q));
            if (byteAt[q] > high)
            {
                break;
            }
            top = q;
        }
        for (int q = top; q > a && byteAt[q] > low; q = placeBefore(byteAt, q))
        {
            if (endsWhiteRun(text, a, q, true))
            {
                return q;
            }
        }
        for (int q = top; q > a && byteAt[q] > low; q = placeBefore(byteAt, q))
        {
            if (endsWhiteRun(text, a, q, false))
            {
                return q;
            }
        }
        if (clusters[0] == null)
        {
            clusters[0] = BreakIterator.getCharacterInstance(Locale.ROOT);
            clusters[0].setText(text);
        }
        for (int q = top; q > a && byteAt[q] > low; q = placeBefore(byteAt, q))
        {
            if (!holdsTogetherAt(text, q) && clusters[0].isBoundary(q))
            {
                return q;
            }
        }
        if (top > a && byteAt[top] > low)
        {
            return top;
        }
        if (a == 0 && head > 0)
        {
            // No place between the head and the end of its room: the head goes alone.
            return head;
        }
        throw new IllegalStateException("no end for a part at char " + a + " of " + text.length());
    }

    /** The place between two code points before the place q (byteAt of groupPartRanges). */
    private static int placeBefore(final int[] byteAt, final int q)
    {
        return (q >= 2 && byteAt[q - 1] < 0) ? q - 2 : q - 1;
    }

    /**
     * Whether a run of white space of the part that starts at the char start ends at the char u (docs/LONG-TEXTS.md
     * 7.2): the char before u is white space (2.1), the code point at u is neither white space nor one that belongs to
     * the one before it, and, for a paragraph, a line break is in the run, within the part.
     */
    private static boolean endsWhiteRun(final String text, final int start, final int u, final boolean paragraph)
    {
        if (u <= start || u >= text.length() || !isTextWhiteSpace(text.charAt(u - 1))
            || isTextWhiteSpace(text.charAt(u)) || !startsWell(text, u))
        {
            return false;
        }
        if (!paragraph)
        {
            return true;
        }
        for (int j = u - 1; j >= start && isTextWhiteSpace(text.charAt(j)); j--)
        {
            if (isTextLineBreak(text.charAt(j)))
            {
                return true;
            }
        }
        return false;
    }

    /** The bytes toxcore gets for a code point from the native layer (AirUtf8Limit.nativeLength). */
    private static int nativeBytes(final int codePoint)
    {
        if (codePoint >= 0x10000)
        {
            return 4;
        }
        if (codePoint != 0 && codePoint < 0x80)
        {
            return 1;
        }
        // U+0000 goes as C0 80, a lone surrogate as three bytes.
        return codePoint < 0x800 ? 2 : 3;
    }

    /**
     * KHANDAQ (task 50, docs/LONG-TEXTS.md 2.1, rule 1): how many chars open text before the words the person wrote:
     * the header of a reply, else the header lines of a forward; 0 for none.
     */
    static int headChars(final String text)
    {
        if (text == null || text.isEmpty())
        {
            return 0;
        }
        final String body = MessageReplyHelper.parse(text).bodyText;
        if (body != null && body.length() < text.length() && text.endsWith(body))
        {
            return text.length() - body.length();
        }
        return forwardHeadChars(text);
    }

    /** KHANDAQ (task 50): how many chars the header lines of a forward take at the start of text; 0 for none. */
    static int forwardHeadChars(final String text)
    {
        final AirForward forward = AirForward.of(text);
        return (forward == null) ? 0 : text.length() - forward.words.length();
    }

    /**
     * The end of the message whose counted part starts at a, and where the next one starts: the last line break,
     * then the last end of a sentence, then the last space in (a + limit / 2, a + limit], else the last place between
     * two whole characters in (a, a + limit].
     */
    private static int[] bestTextCut(final String text, final int a, final int limit, final BreakIterator[] clusters)
    {
        final int end = a + limit;
        final int floor = a + limit / 2;
        for (int i = end; i > floor; i--)
        {
            if (isTextLineBreak(text.charAt(i)))
            {
                final int[] cut = atWhiteSpace(text, a, i);
                if (cut != null)
                {
                    return cut;
                }
            }
        }
        for (int p = end; p > floor; p--)
        {
            final int[] cut = afterSentence(text, a, p);
            if (cut != null)
            {
                return cut;
            }
        }
        for (int i = end; i > floor; i--)
        {
            if (isTextSpace(text.charAt(i)))
            {
                final int[] cut = atWhiteSpace(text, a, i);
                if (cut != null)
                {
                    return cut;
                }
            }
        }
        if (clusters[0] == null)
        {
            clusters[0] = BreakIterator.getCharacterInstance(Locale.ROOT);
            clusters[0].setText(text);
        }
        for (int p = end; p > a; p--)
        {
            if (!holdsTogetherAt(text, p) && clusters[0].isBoundary(p))
            {
                return new int[]{p, p};
            }
        }
        // One cluster longer than a message: between two code points.
        for (int p = end; p > a; p--)
        {
            if (!insideSurrogatePair(text, p))
            {
                return new int[]{p, p};
            }
        }
        return new int[]{end, end};
    }

    /** A cut at the white space at i: the message ends before its run, the next one starts after it. */
    private static int[] atWhiteSpace(final String text, final int a, final int i)
    {
        int end = i;
        while (end > a && isTextWhiteSpace(text.charAt(end - 1)))
        {
            end--;
        }
        final int next = skipTextWhiteSpace(text, i);
        return (end > a && startsWell(text, next)) ? new int[]{end, next} : null;
    }

    /**
     * A cut right after a sentence that ends at p: a run of stops and closers that holds a stop, before white space
     * unless a full stop is in it. The run is looked for within the message, from a.
     */
    private static int[] afterSentence(final String text, final int a, final int p)
    {
        if (!isSentenceMark(text.charAt(p - 1)) || isSentenceMark(text.charAt(p)))
        {
            return null;
        }
        boolean stop = false;
        boolean full = false;
        int j = p;
        while (j > a && isSentenceMark(text.charAt(j - 1)))
        {
            j--;
            final char c = text.charAt(j);
            stop = stop || isAny(c, TEXT_STOPS) || isAny(c, TEXT_FULL_STOPS);
            full = full || isAny(c, TEXT_FULL_STOPS);
        }
        if (!stop || (!full && !isTextWhiteSpace(text.charAt(p))))
        {
            return null;
        }
        final int next = skipTextWhiteSpace(text, p);
        return startsWell(text, next) ? new int[]{p, next} : null;
    }

    /** Whether a message may start at i: never with a code point that belongs to the one before it. */
    private static boolean startsWell(final String text, final int i)
    {
        if (i >= text.length())
        {
            return true;
        }
        final int codePoint = text.codePointAt(i);
        return codePoint != ZERO_WIDTH_JOINER && !extendsCluster(codePoint);
    }

    /**
     * Whether the code points on both sides of i stay in one message: a surrogate pair, CR LF, ZWJ with what is on
     * both sides of it, a mark, a skin tone or a tag with the code point before it, and the two regional indicators
     * of a flag, counted in pairs from the start of their run.
     */
    private static boolean holdsTogetherAt(final String text, final int i)
    {
        if (i <= 0 || i >= text.length())
        {
            return false;
        }
        if (insideSurrogatePair(text, i))
        {
            return true;
        }
        final int before = text.codePointBefore(i);
        final int after = text.codePointAt(i);
        if (before == '\r' && after == '\n')
        {
            return true;
        }
        if (before == ZERO_WIDTH_JOINER || after == ZERO_WIDTH_JOINER || extendsCluster(after))
        {
            return true;
        }
        if (isRegionalIndicator(before) && isRegionalIndicator(after))
        {
            int count = 0;
            int j = i;
            while (j > 0)
            {
                final int codePoint = text.codePointBefore(j);
                if (!isRegionalIndicator(codePoint))
                {
                    break;
                }
                count++;
                j -= Character.charCount(codePoint);
            }
            return count % 2 == 1;
        }
        return false;
    }

    private static boolean insideSurrogatePair(final String text, final int i)
    {
        return i > 0 && i < text.length() && Character.isHighSurrogate(text.charAt(i - 1))
               && Character.isLowSurrogate(text.charAt(i));
    }

    /** A paragraph's end: LF, CR, U+2028, U+2029. */
    private static boolean isTextLineBreak(final char c)
    {
        return c == 0x000A || c == 0x000D || c == 0x2028 || c == 0x2029;
    }

    /** A space a cut may take: U+0020, a tab, U+3000; a no-break space is none. */
    private static boolean isTextSpace(final char c)
    {
        return c == 0x0020 || c == 0x0009 || c == 0x3000;
    }

    private static boolean isTextWhiteSpace(final char c)
    {
        return isTextLineBreak(c) || isTextSpace(c);
    }

    private static int skipTextWhiteSpace(final String text, final int from)
    {
        int i = from;
        while (i < text.length() && isTextWhiteSpace(text.charAt(i)))
        {
            i++;
        }
        return i;
    }

    private static boolean isSentenceMark(final char c)
    {
        return isAny(c, TEXT_STOPS) || isAny(c, TEXT_FULL_STOPS) || isAny(c, TEXT_CLOSERS);
    }

    private static boolean isAny(final char c, final int[] set)
    {
        for (final int member : set)
        {
            if (c == member)
            {
                return true;
            }
        }
        return false;
    }

    /**
     * KHANDAQ (QA live, F15): where to cut text so that at most maxChars chars stay and every grapheme cluster
     * stays whole, for a text that is shortened to a number of chars (the chat list preview). When the first
     * cluster alone is longer than that, the cut falls between two code points, never inside a surrogate
     * pair. text.length() when the text fits.
     */
    static int wholeCharacterCut(final String text, final int maxChars)
    {
        final int length = text.length();
        if (maxChars >= length)
        {
            return length;
        }
        if (maxChars <= 0)
        {
            return 0;
        }
        final BreakIterator clusters = BreakIterator.getCharacterInstance(Locale.ROOT);
        clusters.setText(text);
        final int cut = lastWholeCharacter(text, clusters, 0, 0, maxChars);
        if (cut > 0)
        {
            return cut;
        }
        return Character.isHighSurrogate(text.charAt(maxChars - 1)) && Character.isLowSurrogate(text.charAt(maxChars))
               ? maxChars - 1 : maxChars;
    }

    /**
     * KHANDAQ (0.2.64): where the first maxCharacters user-perceived characters of text end, a grapheme cluster
     * counting as one by the same rules as the cuts above. A push preview counts its text this way, as iOS
     * counts a Character, so that both ends agree on what "the first 140 characters" are. text.length() when
     * the text has no more than that.
     */
    static int wholeCharactersEnd(final String text, final int maxCharacters)
    {
        final int length = text.length();
        if (maxCharacters <= 0)
        {
            return 0;
        }
        // A cluster is at least one char, so a text of no more chars than that has no more clusters either.
        if (maxCharacters >= length)
        {
            return length;
        }
        final BreakIterator clusters = BreakIterator.getCharacterInstance(Locale.ROOT);
        clusters.setText(text);
        int counted = 0;
        int regionalIndicators = 0;
        int i = 0;
        while (i < length)
        {
            final int before = text.codePointAt(i);
            regionalIndicators = isRegionalIndicator(before) ? regionalIndicators + 1 : 0;
            i += Character.charCount(before);
            if (i >= length)
            {
                break;
            }
            if (!holdsTogether(text, i, before, regionalIndicators) && clusters.isBoundary(i))
            {
                counted++;
                if (counted == maxCharacters)
                {
                    return i;
                }
            }
        }
        return length;
    }

    /** The head, text[start, from), as a part of its own, unless there is none. */
    private static void addHead(final List<int[]> ranges, final String text, final int start, final int from)
    {
        final int end = trimEnd(text, start, from);
        if (end > start)
        {
            ranges.add(new int[]{start, end});
        }
    }

    /**
     * The last line break (lineBreak) or the last other white space in (content, end] that a cut can drop,
     * or -1: not one that a mark after it belongs to.
     */
    private static int lastSpace(final String text, final int content, final int end, final boolean lineBreak)
    {
        for (int i = end; i > content; i--)
        {
            final char c = text.charAt(i);
            final boolean wanted = lineBreak ? isLineBreak(c) : !isLineBreak(c) && Character.isWhitespace(c);
            if (wanted && (i + 1 >= text.length() || !extendsCluster(text.codePointAt(i + 1))))
            {
                return i;
            }
        }
        return -1;
    }

    /**
     * Where the part after a cut at white space starts: past that white space, but at the indent of the
     * last line in it when it holds a line break.
     */
    private static int nextStart(final String text, final int cut)
    {
        int lineStart = -1;
        int i = cut;
        while (i < text.length() && Character.isWhitespace(text.charAt(i)))
        {
            if (isLineBreak(text.charAt(i)))
            {
                lineStart = i + 1;
            }
            i++;
        }
        return i < text.length() && lineStart >= 0 ? lineStart : i;
    }

    /**
     * The last cut in (content, end] that leaves every grapheme cluster whole, or -1. The walk starts at
     * from, where the part's cuts may start, so the regional indicators of flags pair up from there.
     */
    private static int lastWholeCharacter(final String text, final BreakIterator clusters, final int from,
                                          final int content, final int end)
    {
        int cut = -1;
        int regionalIndicators = 0;
        int i = from;
        while (i < end)
        {
            final int before = text.codePointAt(i);
            regionalIndicators = isRegionalIndicator(before) ? regionalIndicators + 1 : 0;
            i += Character.charCount(before);
            if (i > content && i <= end && !holdsTogether(text, i, before, regionalIndicators)
                && clusters.isBoundary(i))
            {
                cut = i;
            }
        }
        return cut;
    }

    /**
     * Whether the code points on both sides of index i are one grapheme cluster by the rules that chat text
     * needs: CR LF, an emoji ZWJ sequence, a mark, variation selector, skin tone or emoji tag after its
     * base, and the two regional indicators of a flag. On Android java.text.BreakIterator (ICU) knows them;
     * the JDK 17 that runs the unit tests cuts ZWJ sequences, flags and skin tones.
     */
    private static boolean holdsTogether(final String text, final int i, final int before,
                                         final int regionalIndicators)
    {
        if (i >= text.length())
        {
            return false;
        }
        final int after = text.codePointAt(i);
        if (before == '\r' && after == '\n')
        {
            return true;
        }
        if (before == ZERO_WIDTH_JOINER || after == ZERO_WIDTH_JOINER || extendsCluster(after))
        {
            return true;
        }
        return isRegionalIndicator(after) && regionalIndicators % 2 == 1;
    }

    /** A code point that belongs to the one before it: a mark, a variation selector, a skin tone, a tag. */
    private static boolean extendsCluster(final int codePoint)
    {
        switch (Character.getType(codePoint))
        {
            case Character.NON_SPACING_MARK:
            case Character.ENCLOSING_MARK:
            case Character.COMBINING_SPACING_MARK:
                return true;
            default:
                return (codePoint >= 0x1F3FB && codePoint <= 0x1F3FF) || (codePoint >= 0xE0020 && codePoint <= 0xE007F);
        }
    }

    private static boolean isRegionalIndicator(final int codePoint)
    {
        return codePoint >= 0x1F1E6 && codePoint <= 0x1F1FF;
    }

    private static boolean isLineBreak(final char c)
    {
        return c == '\n' || c == '\r';
    }

    /** The first char in [from, end) that is not white space, or -1. */
    private static int firstNonSpace(final String text, final int from, final int end)
    {
        for (int i = from; i < end; i++)
        {
            if (!Character.isWhitespace(text.charAt(i)))
            {
                return i;
            }
        }
        return -1;
    }

    private static int skipSpace(final String text, final int from)
    {
        int i = from;
        while (i < text.length() && Character.isWhitespace(text.charAt(i)))
        {
            i++;
        }
        return i;
    }

    private static int trimEnd(final String text, final int start, final int end)
    {
        int i = end;
        while (i > start && Character.isWhitespace(text.charAt(i - 1)))
        {
            i--;
        }
        return i;
    }
}
