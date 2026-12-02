package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (01.12.2026, #102): a text of one to three emoji and nothing else is drawn large, without a bubble. One emoji
 * is one grapheme cluster, however many code points it takes. Pure: no set of emoji is asked here
 * (ChatBubbleUiHelper.is_sticker_style_emoji_message asks it after the rule).
 */
public class AirLargeEmojiTest
{
    private static final String SMILE = "\uD83D\uDE42";
    private static final String HEART = "\u2764\uFE0F";
    private static final String THUMB = "\uD83D\uDC4D";
    /** A thumb in a skin tone. */
    private static final String TONED = "\uD83D\uDC4D\uD83C\uDFFD";
    /** A man, a woman, a girl and a boy, joined: one family. */
    private static final String FAMILY = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67\u200D\uD83D\uDC66";
    /** The flag of two letters, T and R. */
    private static final String FLAG = "\uD83C\uDDF9\uD83C\uDDF7";
    /** The flag of Scotland, spelled with tags. */
    private static final String TAG_FLAG = "\uD83C\uDFF4\uDB40\uDC67\uDB40\uDC62\uDB40\uDC73\uDB40\uDC63\uDB40\uDC74"
                                           + "\uDB40\uDC7F";
    private static final String KEYCAP = "1\uFE0F\u20E3";

    @Test
    public void one_two_and_three_emoji_are_large_and_four_are_a_text()
    {
        assertTrue(AirLargeEmoji.is(SMILE));
        assertTrue(AirLargeEmoji.is(SMILE + HEART));
        assertTrue(AirLargeEmoji.is(SMILE + HEART + THUMB));
        assertFalse(AirLargeEmoji.is(SMILE + HEART + THUMB + SMILE));
    }

    @Test
    public void a_joined_family_a_skin_tone_a_flag_and_a_keycap_are_one_emoji_each()
    {
        assertTrue(AirLargeEmoji.is(FAMILY));
        assertTrue(AirLargeEmoji.is(FAMILY + FAMILY + FAMILY));
        assertFalse(AirLargeEmoji.is(FAMILY + FAMILY + FAMILY + FAMILY));
        assertTrue(AirLargeEmoji.is(TONED));
        assertTrue(AirLargeEmoji.is(TONED + TONED + TONED));
        assertFalse(AirLargeEmoji.is(TONED + TONED + TONED + TONED));
        assertTrue(AirLargeEmoji.is(FLAG));
        assertTrue(AirLargeEmoji.is(FLAG + FLAG + FLAG));
        assertFalse(AirLargeEmoji.is(FLAG + FLAG + FLAG + FLAG));
        assertTrue(AirLargeEmoji.is(TAG_FLAG));
        assertTrue(AirLargeEmoji.is(KEYCAP));
        assertTrue(AirLargeEmoji.is(FAMILY + TONED + FLAG));
    }

    @Test
    public void a_heart_with_its_style_and_without_it_is_an_emoji()
    {
        assertTrue(AirLargeEmoji.is(HEART));
        assertTrue(AirLargeEmoji.is("\u2764"));
        // A joined heart: a couple with a heart, a heart on fire.
        assertTrue(AirLargeEmoji.is("\uD83D\uDC68\u200D\u2764\uFE0F\u200D\uD83D\uDC68"));
        assertTrue(AirLargeEmoji.is("\u2764\uFE0F\u200D\uD83D\uDD25"));
        // Signs of text are emoji only with the emoji style.
        assertTrue(AirLargeEmoji.is("\u00A9\uFE0F"));
        assertFalse(AirLargeEmoji.is("\u00A9"));
        assertFalse(AirLargeEmoji.is("\u2122"));
    }

    @Test
    public void digits_letters_and_signs_are_a_text()
    {
        assertFalse(AirLargeEmoji.is("1"));
        assertFalse(AirLargeEmoji.is("123"));
        assertFalse(AirLargeEmoji.is("#"));
        assertFalse(AirLargeEmoji.is("*"));
        assertFalse(AirLargeEmoji.is("1\uFE0F"));
        assertFalse(AirLargeEmoji.is("a"));
        assertFalse(AirLargeEmoji.is(SMILE + "a"));
        assertFalse(AirLargeEmoji.is("a" + SMILE));
        assertFalse(AirLargeEmoji.is(SMILE + "!"));
        assertFalse(AirLargeEmoji.is(":)"));
        assertFalse(AirLargeEmoji.is("\u0645"));
    }

    @Test
    public void half_an_emoji_is_none()
    {
        // One letter of a flag, a joiner with nothing after it, a tag flag without its end.
        assertFalse(AirLargeEmoji.is("\uD83C\uDDF9"));
        assertFalse(AirLargeEmoji.is(SMILE + "\u200D"));
        assertFalse(AirLargeEmoji.is("\u200D" + SMILE));
        assertFalse(AirLargeEmoji.is("\uD83C\uDFF4\uDB40\uDC67\uDB40\uDC62"));
        assertFalse(AirLargeEmoji.is("\uD83D"));
    }

    @Test
    public void white_space_around_the_emoji_does_not_count_and_between_them_it_does()
    {
        assertTrue(AirLargeEmoji.is("  " + SMILE + "\n"));
        assertFalse(AirLargeEmoji.is(SMILE + " " + SMILE));
        assertFalse(AirLargeEmoji.is(SMILE + "\n" + SMILE));
    }

    @Test
    public void nothing_is_no_emoji_and_a_long_text_is_not_looked_at()
    {
        assertFalse(AirLargeEmoji.is(null));
        assertFalse(AirLargeEmoji.is(""));
        assertFalse(AirLargeEmoji.is("   "));
        final StringBuilder joined = new StringBuilder(SMILE);
        while (joined.length() <= AirLargeEmoji.LONGEST)
        {
            joined.append('\u200D').append(SMILE);
        }
        assertFalse(AirLargeEmoji.is(joined));
        // Three of the longest emoji there are fit.
        final String longest = "\uD83D\uDC69\uD83C\uDFFB\u200D\u2764\uFE0F\u200D\uD83D\uDC8B\u200D\uD83D\uDC68\uD83C\uDFFF";
        assertTrue(AirLargeEmoji.is(longest + longest + longest));
        assertTrue(AirLargeEmoji.is(TAG_FLAG + TAG_FLAG + TAG_FLAG));
    }

    @Test
    public void a_quote_or_a_forwarded_line_makes_it_a_text()
    {
        // The row asks of the words alone, and of a reply it asks nothing.
        final String transcript = AntispamOnRequestTest.code(
                BubbleTokens.read("src/main/java/com/zoffcc/applications/trifa/AirTranscript.java"));
        final String bare = transcript.replaceAll("\\s+", "");
        assertTrue(bare.contains("returnparsed!=null&&parsed.reply==null&&isLargeEmoji(parsed.bodyText);"));
        // A forwarded one opens with its header line, which is no emoji.
        assertFalse(AirLargeEmoji.is("\u21AA Amina\n" + SMILE));
    }
}
