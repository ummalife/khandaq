package com.zoffcc.applications.trifa;

import android.graphics.Paint;
import android.graphics.Typeface;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C08): on a narrow phone a long word of an answer of the request card keeps its room: the glyph
 * gives way while the word would not fit beside it ("Join" in Ukrainian on a 360dp phone) and stays for a short answer.
 * The unit tests run without the app's resources, so the words come from the strings files and the sizes from the card
 * (kq_dimens: the row's and the card's 16 a side, 8 between the answers, the accent button's 20 a side, the icon 20, 8
 * before the words), measured at 16 in a semibold face as the button's words are.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class RequestCardGlyphYieldTest
{
    /** The share of one answer on a 360dp phone at density 1: (360 - 2 * 16 - 2 * 16 - 8) / 2. */
    private static final int SHARE_360 = 144;
    /** The room beside the glyph in Accept's share: its 20 a side, the icon 20 and the 8 before the words. */
    private static final int ROOM_360 = SHARE_360 - 2 * 20 - 20 - 8;

    private static Paint buttonWords()
    {
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setTextSize(16);
        paint.setTypeface(Typeface.create(Typeface.DEFAULT, 600, false));
        return paint;
    }

    private static String join(final String values)
    {
        final String file = ChatPinsTest.read("src/main/res/" + values + "/strings_air.xml");
        final Matcher found = Pattern.compile("<string name=\"air_invite_join\">([^<]*)</string>").matcher(file);
        assertTrue(values, found.find());
        return found.group(1);
    }

    @Test
    public void a_short_answer_keeps_its_glyph_on_a_narrow_phone()
    {
        assertTrue(AirGlyphButton.fitsBeside(join("values"), buttonWords(), ROOM_360));
    }

    @Test
    public void a_long_word_takes_the_glyphs_room_and_only_where_it_must()
    {
        final String ukrainian = join("values-uk");
        assertNotNull(ukrainian);
        assertFalse("the word would break inside itself beside the glyph",
                    AirGlyphButton.fitsBeside(ukrainian, buttonWords(), ROOM_360));
        // Without the glyph the word has the room it had before the glyphs came.
        assertTrue(AirGlyphButton.fitsBeside(ukrainian, buttonWords(), ROOM_360 + 20 + 8));
        // Words that wrap are measured word by word: two short words fit where their line would not.
        assertTrue(AirGlyphButton.fitsBeside("Ok Ok Ok Ok Ok Ok Ok Ok", buttonWords(), ROOM_360));
    }

    @Test
    public void the_card_wires_the_yield_and_the_button_draws_no_glyph_while_it_yields()
    {
        final String button = ChatPinsTest.bare(ChatPinsTest.read("src/main/java/com/zoffcc/applications/trifa/AirGlyphButton.java"));
        assertTrue(button.contains("finalbooleanshown=fitsBeside(getText(),getPaint(),room);"));
        assertTrue(button.contains("if(glyph==null||!glyphShown||layout==null||layout.getLineCount()==0)"));
        assertTrue(button.contains("setPaddingRelative(basePaddingStart+(shown?glyphSize+glyphGap:0),"));
    }
}
