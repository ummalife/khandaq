package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2): the chat list's sizes from the tokens rather than by hand. A section's caption over the rows
 * (the list's headers and those of the search results) is the kit's .sec-cap, the role Section.Label (14, 500); the
 * line under the filter shown is the token stroke-rule.
 */
public class AirListTokensTest
{
    private static final String RES = "src/main/res/";

    @Test
    public void the_captions_over_the_rows_are_the_kits_section_label()
    {
        assertTrue(BubbleTokens.read(RES + "layout/air_section_header.xml").contains(
                "android:textAppearance=\"@style/TextAppearance.KQ.Section.Label\""));
        final String search = BubbleTokens.read(RES + "layout/item_global_search_header.xml");
        assertTrue(search.contains("android:textAppearance=\"@style/TextAppearance.KQ.Section.Label\""));
        assertFalse("no size by hand", search.contains("android:textSize="));
        for (final String folder : new String[]{"values", "values-ar"})
        {
            assertTrue(folder, BubbleTokens.read(RES + folder + "/kq_type.xml").contains(
                    "<style name=\"TextAppearance.KQ.Section.Label\" parent=\"\">"));
        }
    }

    @Test
    public void the_line_under_the_filter_is_the_rule_of_the_tokens()
    {
        assertTrue(BubbleTokens.read(RES + "layout/air_pill.xml").contains(
                "android:layout_height=\"@dimen/kq_stroke_rule\""));
        assertFalse(BubbleTokens.read(RES + "values/air_dimens.xml").contains("air_tab_line"));
    }
}
