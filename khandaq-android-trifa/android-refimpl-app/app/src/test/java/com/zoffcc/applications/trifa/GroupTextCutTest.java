package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1 and 7.2): what holds of every cut of a text to a group, beyond the
 * cases of the reference (LongTextVectorsTest): the parts put together are the message, each fits one message of the
 * group, none but the last is shorter than 1030 bytes unless it is the head alone, no cut falls inside a code point,
 * the head stays whole in the first part, and a text of 4096 characters goes in at most 14 parts. The field, a text
 * with no file and the queue read one head (GroupWholeSend.headOf), so a text is cut the same whichever way it goes.
 */
public class GroupTextCutTest
{
    private static final int ROOM = AirGroupModel.COMPOSE_LIMIT_BYTES;
    /** The room of a part in a topic: its block, "[KQ|t|", 16 hex and "]\n", takes 24 bytes (LONG-TEXTS.md 7.1). */
    private static final int TOPIC_ROOM = ROOM - 24;
    private static final String HEADER = "[KQ|7|ABCDEF12|1731370000000|Amina]\nHello\n[KQ/end]\n";
    private static final String FAMILY = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67";
    private static final String FLAG = "\uD83C\uDDE9\uD83C\uDDEA";
    private static final String THUMB = "\uD83D\uDC4D\uD83C\uDFFD";
    private static final String E_ACUTE = "e\u0301";
    private static final String[] PIECES = {"word", "слово", "كلمة", "词语", "x", "\uD83D\uDE00", THUMB, FAMILY,
                                            FLAG, E_ACUTE, " ", " ", " ", "\n", "\n\n", "\t", "\u3000", "\u00A0",
                                            ". ", "!\n"};

    @Test
    public void the_parts_put_together_are_the_message_and_each_fits_one_message_of_the_group()
    {
        final Random random = new Random(50_2026L);
        for (int run = 0; run < 400; run++)
        {
            final String head = (run % 4 == 0) ? HEADER : (run % 4 == 1) ? repeat("h", 1371) : "";
            final String message = head + randomText(random, 1 + random.nextInt(5000));
            for (final int room : new int[]{ROOM, TOPIC_ROOM})
            {
                check(message, head.length(), room, "run " + run + " room " + room);
            }
        }
    }

    @Test
    public void a_cut_at_white_space_leaves_it_at_the_end_of_the_part_before_and_a_line_break_comes_first()
    {
        // Words of 5 letters and a space: every window has the end of a run of white space; a line break past the
        // floor wins over every space after it.
        final String text = repeat("word ", 230) + "\n" + repeat("word ", 300);
        final List<int[]> parts = MessageSplitter.groupPartRanges(text, 0, ROOM);
        assertEquals(1151, parts.get(0)[1]);
        assertEquals('\n', text.charAt(parts.get(0)[1] - 1));
        for (int i = 0; i + 1 < parts.size(); i++)
        {
            final int end = parts.get(i)[1];
            assertTrue("part " + i + " ends with its white space", Character.isWhitespace(text.charAt(end - 1)));
            assertFalse("part " + (i + 1) + " opens with a word", Character.isWhitespace(text.charAt(end)));
        }
    }

    @Test
    public void the_head_stays_whole_in_the_first_part_and_a_head_of_the_room_or_more_is_cut_as_the_words_are()
    {
        final String words = repeat("слово ", 400);
        final List<int[]> parts = MessageSplitter.groupPartRanges(HEADER + words, HEADER.length(), ROOM);
        assertTrue(parts.get(0)[1] > HEADER.length());
        // A head of two lines, 1252 bytes, its line breaks in the window of the first part: it is no end there, the
        // first part ends at the last space of the words in its room, byte 1362.
        final String lines = repeat("h", 1100) + "\n" + repeat("h", 150) + "\n";
        assertEquals(1252 + 60, MessageSplitter.groupPartRanges(lines + words, lines.length(), ROOM).get(0)[1]);
        // A head of 1371 bytes before a letter of 2: no place in the window, the head goes alone.
        final String full = repeat("h", 1371);
        assertEquals(1371, MessageSplitter.groupPartRanges(full + words, full.length(), ROOM).get(0)[1]);
        // A head of 1372 bytes leaves no room: it is cut as the words are, at the room.
        final String over = repeat("h", 1400);
        final List<int[]> cut = MessageSplitter.groupPartRanges(over + words, over.length(), ROOM);
        assertEquals(1372, cut.get(0)[1]);
    }

    @Test
    public void emoji_flags_and_accents_stay_whole_where_no_space_is_left()
    {
        // A family of three joined by ZWJ (8 chars), a flag (4), a thumb with its skin tone (4), an e and its accent
        // (2): a part starts only where one of them starts.
        final String unit = FAMILY + FLAG + THUMB + E_ACUTE;
        final int[] starts = {0, FAMILY.length(), FAMILY.length() + FLAG.length(),
                              FAMILY.length() + FLAG.length() + THUMB.length()};
        final String text = repeat(unit, 400);
        final List<int[]> parts = MessageSplitter.groupPartRanges(text, 0, ROOM);
        assertTrue(parts.size() > 10);
        for (final int[] part : parts)
        {
            boolean whole = false;
            for (final int start : starts)
            {
                whole = whole || part[0] % unit.length() == start;
            }
            assertTrue("a part starts at char " + part[0] + ", inside a character", whole);
        }
        check(text, 0, ROOM, "clusters");
    }

    @Test
    public void a_message_of_4096_characters_goes_in_at_most_14_parts()
    {
        // Lines of 344 letters of 3 bytes, each part as short as the floor lets it: the worst a message holds.
        final StringBuilder lines = new StringBuilder();
        while (lines.length() < MessageSplitter.TEXT_LIMIT_CHARS)
        {
            lines.append(repeat("词", 344)).append('\n');
        }
        final String head = repeat("h", 1371);
        final String text = head + lines.substring(0, MessageSplitter.TEXT_LIMIT_CHARS);
        final List<MessageSplitter.GroupCut> messages = MessageSplitter.groupMessages(text, head.length(), ROOM);
        assertEquals(1, messages.size());
        assertTrue(messages.get(0).parts.size() + " parts", messages.get(0).parts.size() <= 14);
        check(text, head.length(), ROOM, "4096 letters of 3 bytes");
    }

    @Test
    public void a_text_goes_as_the_parts_of_its_messages_of_4096_characters_in_their_order()
    {
        final String body = repeat("слово ", 1000);
        final String wire = HEADER + body;
        final List<MessageSplitter.GroupCut> messages = MessageSplitter.groupMessages(wire, HEADER.length(), ROOM);
        assertEquals(2, messages.size());
        assertEquals(0, messages.get(0).start);
        assertTrue(messages.get(0).end - HEADER.length() <= MessageSplitter.TEXT_LIMIT_CHARS);
        final List<int[]> rows = AirGroupModel.textRows(wire);
        final List<int[]> want = new ArrayList<>();
        for (final MessageSplitter.GroupCut message : messages)
        {
            assertEquals(message.start, message.parts.get(0)[0]);
            assertEquals(message.end, message.parts.get(message.parts.size() - 1)[1]);
            want.addAll(message.parts);
        }
        assertEquals(want.size(), rows.size());
        for (int i = 0; i < rows.size(); i++)
        {
            assertEquals(want.get(i)[0], rows.get(i)[0]);
            assertEquals(want.get(i)[1], rows.get(i)[1]);
        }
        // 4096 characters of words go as one message, one more as two.
        assertEquals(1, MessageSplitter.groupMessages(repeat("a", 4096), 0, ROOM).size());
        assertEquals(2, MessageSplitter.groupMessages(repeat("a", 4097), 0, ROOM).size());
        assertTrue(AirGroupModel.textRows("").isEmpty());
    }

    /**
     * 7.2: a head of fewer than 1030 bytes leaves the cut as no head does, as the window of the first part starts past
     * it; one of 1030 bytes and more stays whole in the first part, with words after it. The field (textRows), a text
     * with no file (MediaSendPreviewHelper.sendGroupText) and the queue (GroupWholeSend.partsOf) read one head, so they
     * cut alike on both sides: a head of mentions whose line break ends at byte 1029, then at byte 1030, the one place
     * where the head changes the cut.
     */
    @Test
    public void the_field_and_the_queue_cut_alike_on_both_sides_of_a_head_of_1030_bytes()
    {
        final String words = repeat("word ", 500).trim();
        for (final int headBytes : new int[]{1029, 1030})
        {
            final String head = mentionHead(headBytes);
            assertEquals(headBytes, AirUtf8Limit.nativeLength(head));
            final String text = head + words;
            assertEquals(head.length(), GroupWholeSend.headOf(text));
            final List<int[]> field = AirGroupModel.textRows(text);
            final List<MessageSplitter.GroupCut> messages =
                    MessageSplitter.groupMessages(text, GroupWholeSend.headOf(text), ROOM);
            assertEquals(1, messages.size());
            final List<int[]> queue = new ArrayList<>();
            int at = 0;
            for (final String part : GroupWholeSend.partsOf(text))
            {
                queue.add(new int[]{at, at + part.length()});
                at += part.length();
            }
            final String why = headBytes + " bytes of head";
            assertSameCut(why + ", the field and a text with no file", field, messages.get(0).parts);
            assertSameCut(why + ", the field and the queue", field, queue);
            final List<int[]> noHead = MessageSplitter.groupPartRanges(text, 0, ROOM);
            if (headBytes < 1030)
            {
                assertSameCut(why + ", as with no head", noHead, field);
            }
            else
            {
                assertEquals(why + ": with no head, the first part is the head alone", head.length(), noHead.get(0)[1]);
                assertTrue(why + ": words after the head in the first part", field.get(0)[1] > head.length());
            }
            check(text, head.length(), ROOM, why);
        }
    }

    /** A block of mentions as the field writes one before the words: of bytes bytes, with its line break. */
    private static String mentionHead(final int bytes)
    {
        final int room = bytes - GroupMentionHelper.MENTION_BLOCK_PREFIX.length()
                         - GroupMentionHelper.MENTION_BLOCK_SUFFIX.length() - 1;
        final StringBuilder payload = new StringBuilder();
        for (int i = 1; payload.length() + 74 <= room; i++)
        {
            if (payload.length() > 0)
            {
                payload.append(';');
            }
            payload.append(repeat(String.format(Locale.ROOT, "%02X", i), 32));
            payload.append(String.format(Locale.ROOT, ":member%02d", i));
        }
        payload.append(repeat("x", room - payload.length()));
        return GroupMentionHelper.MENTION_BLOCK_PREFIX + payload + GroupMentionHelper.MENTION_BLOCK_SUFFIX + "\n";
    }

    private static void assertSameCut(final String why, final List<int[]> want, final List<int[]> got)
    {
        assertEquals(why + ": parts", want.size(), got.size());
        for (int i = 0; i < want.size(); i++)
        {
            assertEquals(why + ": start of part " + i, want.get(i)[0], got.get(i)[0]);
            assertEquals(why + ": end of part " + i, want.get(i)[1], got.get(i)[1]);
        }
    }

    /** What every cut of message holds; why names the case. */
    private static void check(final String message, final int headChars, final int room, final String why)
    {
        final List<int[]> parts = MessageSplitter.groupPartRanges(message, headChars, room);
        final StringBuilder whole = new StringBuilder();
        int at = 0;
        final int headBytes = AirUtf8Limit.nativeLength(message.substring(0, headChars));
        for (int i = 0; i < parts.size(); i++)
        {
            final int[] part = parts.get(i);
            assertEquals(why + ": part " + i + " starts where the one before ended", at, part[0]);
            assertTrue(why + ": part " + i + " is not empty", part[1] > part[0]);
            final String piece = message.substring(part[0], part[1]);
            final int bytes = AirUtf8Limit.nativeLength(piece);
            assertTrue(why + ": part " + i + " holds " + bytes, bytes <= room);
            assertFalse(why + ": no cut inside a surrogate pair",
                        part[0] > 0 && Character.isLowSurrogate(message.charAt(part[0]))
                        && Character.isHighSurrogate(message.charAt(part[0] - 1)));
            if (i + 1 < parts.size())
            {
                final boolean headAlone = i == 0 && part[1] == headChars && headBytes < room;
                assertTrue(why + ": part " + i + " of " + bytes + " bytes", bytes >= 1030 || headAlone);
            }
            if (i == 0 && headChars > 0 && headBytes < room && AirUtf8Limit.nativeLength(message) > room)
            {
                assertTrue(why + ": the head stays whole in the first part", part[1] >= headChars);
            }
            whole.append(piece);
            at = part[1];
        }
        assertEquals(why + ": the parts put together are the message", message, whole.toString());
        if (AirUtf8Limit.nativeLength(message) <= room)
        {
            assertEquals(why + ": a message that fits is one part", 1, parts.size());
        }
    }

    private static String randomText(final Random random, final int units)
    {
        final StringBuilder text = new StringBuilder();
        while (text.length() < units)
        {
            text.append(PIECES[random.nextInt(PIECES.length)]);
        }
        return text.toString();
    }

    private static String repeat(final String s, final int times)
    {
        final StringBuilder out = new StringBuilder(s.length() * times);
        for (int i = 0; i < times; i++)
        {
            out.append(s);
        }
        return out.toString();
    }
}
