package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static com.zoffcc.applications.trifa.SettingsParitySource.body;
import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C11; DIFFS.md W3, main's decision 17.12.2026): with the phone's largest text a value of Settings
 * goes under its title, on a line of its own at the end, before the title has to break inside a word ("Оформлен / ие"):
 * the glyph of the row is counted in what the words have beside the value.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class SettingsValueBelowTest
{
    // ---- a value of Settings ----

    @Test
    public void the_value_goes_under_the_title_before_the_title_breaks_in_a_word()
    {
        // "Appearance" at 200 % with its value: beside it the widest word does not fit once the glyph is counted.
        final int width = 361 - 28 - 8;
        final int beside = (20 + 12) + (16 + 8);
        assertFalse("without the glyph it seemed to fit", AirSettingRow.valueGoesBelow(180f, 110f, width - (16 + 8)));
        assertTrue(AirSettingRow.valueGoesBelow(180f, 110f, width - beside));
        assertFalse(AirSettingRow.valueGoesBelow(60f, 110f, width - beside));
        final String row = java("AirSettingRow.java");
        assertTrue(body(row, "protected void onMeasure(final int widthMeasureSpec, final int heightMeasureSpec)")
                           .contains("- besideWords();"));
        final String beside0 = body(row, "private int besideWords()");
        assertTrue(beside0.contains("if (child == texts || child == value || child.getVisibility() == GONE) { continue; }"));
        assertTrue(beside0.contains("taken += width + params.getMarginStart() + params.getMarginEnd();"));
        assertTrue(row.contains("valueBelow.setTextAlignment(TEXT_ALIGNMENT_VIEW_END);"));
    }
}
