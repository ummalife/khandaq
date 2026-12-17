package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C03 forward): Forward's choice of chats searches in the kit's search field and lists the kit's
 * rows, a tile of 40 and a hairline between each two; what it lists, marks and sends is tested where it was
 * (AirForwardPickerTest, AirMessageMenuWiringTest). Read from the source, as the other audit tests read theirs.
 */
public class ForwardPickerLookTest
{
    private static final String PICKER = "src/main/java/com/zoffcc/applications/trifa/AirForwardPicker.java";

    private static int count(final String text, final String part)
    {
        int n = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + 1))
        {
            n++;
        }
        return n;
    }

    @Test
    public void both_choices_search_in_the_kits_search_field()
    {
        final String picker = ChatPinsTest.bare(ChatPinsTest.read(PICKER));
        assertEquals(2, count(picker, "finalAirQueryFieldquery=AirQueryField.inflate(themed,"
                                      + "R.string.air_forward_search);finalEditTextsearch=query.input;"
                                      + "sheet.add(query.root,R.dimen.kq_space_12);"));
        assertFalse(picker.contains("searchField("));
        // The comment keeps the design's field.
        final String comment = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(PICKER),
                                                                   "private static EditText commentField("));
        assertTrue(comment.contains("comment.setBackgroundResource(R.drawable.air_bg_field);"));
        assertTrue(comment.contains("comment.setHint(R.string.air_forward_comment_hint);"));
        assertTrue(comment.contains("comment.setMaxLines(5);"));
    }

    @Test
    public void the_rows_are_the_kits_with_a_hairline_between_them()
    {
        final String list = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(PICKER),
                                                                "private static RecyclerView list("));
        assertTrue(list.contains("list.addItemDecoration(newAirRowHairline(themed));"));
        final String row = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(PICKER),
                                                               "public Holder onCreateViewHolder("));
        assertTrue(row.contains("finalintvertical=res.getDimensionPixelSize(R.dimen.kq_spacing_row_block);"));
        assertTrue(row.contains("finalinttileSide=res.getDimensionPixelSize(R.dimen.kq_size_tile_header);"));
        assertTrue(row.contains("wordsParams.setMarginStart(res.getDimensionPixelSize(R.dimen.kq_spacing_row_gap));"));
        assertEquals(40f, BubbleTokens.dimension("kq_size_tile_header"), 0f);
        assertEquals(10f, BubbleTokens.dimension("kq_spacing_row_block"), 0f);
    }
}
