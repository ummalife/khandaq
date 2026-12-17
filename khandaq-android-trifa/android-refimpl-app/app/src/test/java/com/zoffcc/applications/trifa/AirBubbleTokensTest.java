package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (01.12.2026, #102): the sizes the views of a bubble are built with are the tokens of the design. The two that
 * are measured in unit tests without the app's resources (AirEntryMetaLayout, AirBubbleLayout) hold them in dp, so they
 * are compared here with the generated file; the others read the tokens themselves.
 */
public class AirBubbleTokensTest
{
    private static void token(final String name, final int dp)
    {
        assertEquals(name, BubbleTokens.dimension(name), dp, 0f);
    }

    @Test
    public void the_meta_is_placed_by_the_tokens()
    {
        token("kq_space_8", AirEntryMetaLayout.GAP_TO_TEXT_DP);
        token("kq_space_4", AirEntryMetaLayout.GAP_IN_META_DP);
        token("kq_spacing_bubble_inline", AirEntryMetaLayout.UNDER_PICTURE_SIDE_DP);
        token("kq_spacing_bubble_block", AirEntryMetaLayout.UNDER_PICTURE_BOTTOM_DP);
        token("kq_space_6", AirEntryMetaLayout.MEDIA_PLATE_INSET_DP);
        token("kq_space_6", AirEntryMetaLayout.MEDIA_PLATE_SIDE_DP);
        token("kq_space_2", AirEntryMetaLayout.MEDIA_PLATE_VERTICAL_DP);
        token("kq_space_2", AirEntryMetaLayout.SERVICE_PLATE_GAP_DP);
        token("kq_space_10", AirEntryMetaLayout.SERVICE_PLATE_SIDE_DP);
        token("kq_space_4", AirEntryMetaLayout.SERVICE_PLATE_VERTICAL_DP);
        token("kq_radius_bubble", AirEntryMetaLayout.SERVICE_PLATE_RADIUS_DP);
    }

    @Test
    public void a_bubble_is_padded_by_the_tokens()
    {
        // Redesign v2 (16.12.2026): 9 by 12 (8 by 12 before).
        token("kq_spacing_bubble_inline", AirBubbleLayout.SIDE_DP);
        token("kq_spacing_bubble_block", AirBubbleLayout.VERTICAL_DP);
        // Redesign v2 (W1): the kit's .km-author, 4 under the name (2 before).
        token("kq_space_4", AirBubbleLayout.AFTER_NAME_DP);
        token("kq_space_4", AirBubbleLayout.AFTER_LINE_DP);
        token("kq_space_10", AirBubbleLayout.LINE_SIDE_DP);
        token("kq_space_4", AirBubbleLayout.LINE_VERTICAL_DP);
        token("kq_size_bubble_min", AirBubbleLayout.PICTURE_MIN_DP);
        // A picture or a map stands space 4 in from its bubble, its corners the bubble's radius less that.
        token("kq_space_4", AirBubbleLayout.PICTURE_INSET_DP);
        token("kq_space_10", AirEntryMetaLayout.INSET_PICTURE_SIDE_DP);
        assertEquals(BubbleTokens.dimension("kq_radius_bubble") - BubbleTokens.dimension("kq_space_4"),
                     AirBubbleLayout.PICTURE_RADIUS_DP, 0f);
        // What stands under a picture keeps the padding of the bubble.
        assertEquals(AirBubbleLayout.SIDE_DP, AirEntryMetaLayout.UNDER_PICTURE_SIDE_DP);
        assertEquals(AirBubbleLayout.VERTICAL_DP, AirEntryMetaLayout.UNDER_PICTURE_BOTTOM_DP);
    }

    @Test
    public void the_sizes_of_the_contract_are_the_values_of_the_tokens()
    {
        token("kq_radius_bubble", 16);
        token("kq_radius_bubble_inner", 6);
        token("kq_radius_tail", 4);
        token("kq_spacing_related", 4);
        token("kq_spacing_between", 10);
        assertTrue(BubbleTokens.read("src/main/res/values/kq_dimens.xml")
                               .contains("<item name=\"kq_ratio_bubble_width\" format=\"float\" type=\"dimen\">0.94</item>"));
        assertEquals(940, AirBubbleWidth.COLUMN_SHARE_PER_MILLE);
        token("kq_size_bubble_measure", 520);
        token("kq_size_text_measure", 760);
        token("kq_size_tile_compact", 28);
        token("kq_text_body", AirBubbleWidth.DEFAULT_MESSAGE_SIZE_DP);
    }

    @Test
    public void the_margin_of_the_column_is_the_kits_12_and_16_on_a_tablet()
    {
        final Map<String, String> phone = BubbleTokens.values("values/air_dimens.xml");
        final Map<String, String> tablet = BubbleTokens.values("values-sw600dp/air_dimens.xml");
        // Redesign v2 (17.12.2026): spacing.chat, the kit's .log padding; it was 8.
        assertEquals("@dimen/kq_spacing_chat", phone.get("air_bubble_margin"));
        assertEquals(12f, BubbleTokens.dimension("kq_spacing_chat"), 0f);
        assertEquals("@dimen/kq_space_16", tablet.get("air_bubble_margin"));
        assertEquals("only the margin differs on a tablet", 1, tablet.size());
    }

    @Test
    public void the_run_reads_its_radii_and_its_gaps_from_the_tokens()
    {
        final String sizes = AntispamOnRequestTest.code(
                BubbleTokens.read("src/main/java/com/zoffcc/applications/trifa/AirBubbles.java")).replaceAll("\\s+", "");
        assertTrue(sizes.contains("finalinttail=res.getDimensionPixelSize(R.dimen.kq_radius_tail);"
                                  + "sizes=newAirBubbleRun.Sizes(res.getDimensionPixelSize(R.dimen.kq_radius_bubble),"
                                  + "tail,tail,res.getDimensionPixelSize(R.dimen.kq_spacing_related),"
                                  + "res.getDimensionPixelSize(R.dimen.kq_spacing_between))"));
    }

    @Test
    public void the_widest_bubble_takes_the_share_of_the_column_the_token_gives()
    {
        final java.util.regex.Matcher ratio = java.util.regex.Pattern
                .compile("<item name=\"kq_ratio_bubble_width\" format=\"float\" type=\"dimen\">([0-9.]+)</item>")
                .matcher(BubbleTokens.read("src/main/res/values/kq_dimens.xml"));
        assertTrue(ratio.find());
        assertEquals(Math.round(Float.parseFloat(ratio.group(1)) * 1000f), AirBubbleWidth.COLUMN_SHARE_PER_MILLE);
    }
}
