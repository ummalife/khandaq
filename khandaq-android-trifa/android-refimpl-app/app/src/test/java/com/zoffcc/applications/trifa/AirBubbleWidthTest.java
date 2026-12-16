package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * KHANDAQ (01.12.2026, #102): the column of the conversation and the widest bubble in it (design/DESIGN.md, "Bubbles:
 * the conversation on every client", Sides and width), at 1dp to 1px.
 */
public class AirBubbleWidthTest
{
    private static final int MEASURE = 520;
    private static final int PHONE_MARGIN = 8;
    private static final int TABLET_MARGIN = 16;
    private static final int TILE = 28 + 8;

    private static int widest(final int log, final int margin, final int beside, final float fontScale)
    {
        return AirBubbleWidth.widest(AirBubbleWidth.column(log), margin, beside, MEASURE, fontScale);
    }

    /**
     * KHANDAQ (inbox #138, owner 04.12.2026): the whole log at any width, as in Telegram; it stopped at the text
     * measure (760) in the middle of a tablet, and both sides of a conversation stood in the middle.
     */
    @Test
    public void the_column_is_the_whole_log_at_any_width()
    {
        assertEquals(360, AirBubbleWidth.column(360));
        assertEquals(760, AirBubbleWidth.column(760));
        assertEquals(1280, AirBubbleWidth.column(1280));
        assertEquals(2560, AirBubbleWidth.column(2560));
        assertEquals(0, AirBubbleWidth.column(-1));
    }

    @Test
    public void a_bubble_takes_at_most_its_share_of_the_column_rounded_down()
    {
        // Redesign v2 (16.12.2026): 0.94 of the column, four fifths before. 0.94 of 360 is 338.4; the margins leave 344.
        assertEquals(338, widest(360, PHONE_MARGIN, 0, 1f));
        assertEquals(386, widest(411, PHONE_MARGIN, 0, 1f));
        assertEquals(387, widest(412, PHONE_MARGIN, 0, 1f));
        // Exactly, in whole numbers.
        assertEquals(564, AirBubbleWidth.widest(600, TABLET_MARGIN, 0, 650, 1f));
    }

    @Test
    public void and_at_most_the_measure_of_a_bubble()
    {
        assertEquals(MEASURE, widest(600, TABLET_MARGIN, 0, 1f));
        assertEquals(MEASURE, widest(650, TABLET_MARGIN, 0, 1f));
        assertEquals(MEASURE, widest(760, TABLET_MARGIN, 0, 1f));
        assertEquals(MEASURE, widest(1280, TABLET_MARGIN, 0, 1f));
    }

    @Test
    public void the_tile_is_not_counted_and_only_keeps_its_room()
    {
        // Where the column is too narrow for both the bubble gives way.
        assertEquals(360 - 2 * PHONE_MARGIN - TILE, widest(360, PHONE_MARGIN, TILE, 1f));
        assertEquals(240 - 2 * PHONE_MARGIN - TILE, widest(240, PHONE_MARGIN, TILE, 1f));
        assertEquals(224, widest(240, PHONE_MARGIN, 0, 1f));
    }

    @Test
    public void at_the_accessibility_text_sizes_it_is_the_whole_column_between_its_margins()
    {
        assertEquals(338, widest(360, PHONE_MARGIN, 0, 1.29f));
        assertEquals(344, widest(360, PHONE_MARGIN, 0, 1.3f));
        assertEquals(344, widest(360, PHONE_MARGIN, 0, 2f));
        assertEquals(1280 - 2 * TABLET_MARGIN, widest(1280, TABLET_MARGIN, 0, 1.3f));
        assertEquals(1.3f, AirBubbleWidth.WHOLE_COLUMN_FONT_SCALE, 0f);
    }

    @Test
    public void the_measure_grows_and_shrinks_with_the_size_of_a_message()
    {
        assertEquals(520, AirBubbleWidth.inProportion(MEASURE, 16f, AirBubbleWidth.DEFAULT_MESSAGE_SIZE_DP));
        assertEquals(650, AirBubbleWidth.inProportion(MEASURE, 20f, AirBubbleWidth.DEFAULT_MESSAGE_SIZE_DP));
        assertEquals(455, AirBubbleWidth.inProportion(MEASURE, 14f, AirBubbleWidth.DEFAULT_MESSAGE_SIZE_DP));
        // In proportion to the body size of the tokens.
        assertEquals(16, AirBubbleWidth.DEFAULT_MESSAGE_SIZE_DP);
        assertEquals(MEASURE, AirBubbleWidth.inProportion(MEASURE, 16f, 0f));
        // In a wide column a larger message has a wider bubble, still within its share of the column.
        assertEquals(650, AirBubbleWidth.widest(760, TABLET_MARGIN, 0, 650, 1f));
        assertEquals(714, AirBubbleWidth.widest(760, TABLET_MARGIN, 0, 800, 1f));
    }

    @Test
    public void no_room_at_all_is_no_width()
    {
        assertEquals(0, widest(0, PHONE_MARGIN, TILE, 1f));
        assertEquals(0, widest(10, PHONE_MARGIN, TILE, 1.3f));
    }
}
