package com.zoffcc.applications.trifa;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;

import androidx.core.graphics.ColorUtils;
import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (W9, 18.12.2026, high): the place of a search in a conversation (a person's and a group's) is the kit's mark,
 * as the list's search marks a message found: bold, in ink, on the tint (selected). It was pure yellow (#FFFF00) under
 * the bubble's own ink, and white words on it could not be read in the dark theme. The mark is one piece
 * (ChatSearchMarks.mark) for the words of a bubble, a caption, a file's name, a service line and a forwarded line.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ChatSearchMarkColourTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void the_mark_is_bold_ink_on_the_tint()
    {
        final Context context = BubbleTokens.context(ApplicationProvider.getApplicationContext(), 1f);
        final SpannableString words = new SpannableString("the route plan");
        ChatSearchMarks.mark(context, words, 4, 9);
        final BackgroundColorSpan[] grounds = words.getSpans(0, words.length(), BackgroundColorSpan.class);
        assertEquals(1, grounds.length);
        assertEquals(BubbleTokens.color("kq_selected", false), grounds[0].getBackgroundColor());
        assertFalse("no yellow", grounds[0].getBackgroundColor() == Color.YELLOW);
        final ForegroundColorSpan[] inks = words.getSpans(0, words.length(), ForegroundColorSpan.class);
        assertEquals(1, inks.length);
        assertEquals(BubbleTokens.color("kq_ink", false), inks[0].getForegroundColor());
        final StyleSpan[] styles = words.getSpans(0, words.length(), StyleSpan.class);
        assertEquals(1, styles.length);
        assertEquals(Typeface.BOLD, styles[0].getStyle());
        for (final Object span : new Object[]{grounds[0], inks[0], styles[0]})
        {
            assertEquals(4, words.getSpanStart(span));
            assertEquals(9, words.getSpanEnd(span));
            assertEquals(Spanned.SPAN_EXCLUSIVE_EXCLUSIVE, words.getSpanFlags(span));
        }
    }

    @Test
    public void the_ink_reads_on_the_tint_in_both_themes_where_white_on_yellow_did_not()
    {
        for (final boolean dark : new boolean[]{false, true})
        {
            final double contrast = ColorUtils.calculateContrast(BubbleTokens.color("kq_ink", dark),
                                                                 BubbleTokens.color("kq_selected", dark));
            assertTrue((dark ? "dark " : "light ") + contrast, contrast >= 4.5);
        }
        // The bubble's words in the dark theme on the old yellow.
        assertTrue(ColorUtils.calculateContrast(Color.WHITE, Color.YELLOW) < 1.5);
    }

    @Test
    public void every_place_of_a_search_takes_the_one_mark()
    {
        final String view = ChatPinsTest.bare(ChatPinsTest.read(
                "src/main/java/com/luseen/autolinklibrary/EmojiTextViewLinks.java"));
        assertTrue(view.contains("com.zoffcc.applications.trifa.ChatSearchMarks.mark(tv.getContext(),spannableString,"
                                 + "place[0],place[0]+place[1]);"));
        assertFalse(view.contains("SEARCH_MARK"));
        assertFalse(view.contains("Color.YELLOW"));
        final String line = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "AirSystemLine.java"));
        assertTrue(line.contains("ChatSearchMarks.mark(context,text,at,at+needle.length());"));
        assertFalse(line.contains("Color.YELLOW"));
        final String marks = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "ChatSearchMarks.java"));
        assertTrue(marks.contains("mark(context,out,place[0],place[0]+place[1]);"));
        assertTrue(marks.contains("newBackgroundColorSpan(AirUi.color(context,R.color.kq_selected))"));
        assertTrue(marks.contains("newForegroundColorSpan(AirUi.color(context,R.color.kq_ink))"));
    }
}
