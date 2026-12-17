package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, W4): Photos and videos of a chat as the kit's mosaic (.mm-large-grid): the newest day's first
 * tile two columns and two rows, the next two beside it, then three a row, a last one that would leave a cell empty
 * two columns wide; every other day the plain grid of three. The corners of a day's block are its tiles' at them.
 */
public class ChatGalleryMosaicTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private static String at(final ChatGalleryMosaic.Place p)
    {
        return (p.big ? "B" : (p.wide ? "W" : "t")) + p.column + "," + p.row + "x" + p.span
               + (p.topStart ? " ts" : "") + (p.topEnd ? " te" : "") + (p.bottomStart ? " bs" : "")
               + (p.bottomEnd ? " be" : "");
    }

    private static String places(final int count, final boolean newest)
    {
        final StringBuilder out = new StringBuilder();
        for (final ChatGalleryMosaic.Place place : ChatGalleryMosaic.places(count, newest))
        {
            out.append(at(place)).append(" | ");
        }
        return out.toString();
    }

    @Test
    public void the_kits_five_of_today()
    {
        // The kit's Today: the big one, two beside it, then one and a wide one under them.
        assertEquals("B0,0x2 ts | t2,0x1 te | t2,1x1 | t0,2x1 bs | W1,2x2 be | ", places(5, true));
    }

    @Test
    public void three_fill_the_head_and_round_its_corners()
    {
        assertEquals("B0,0x2 ts bs | t2,0x1 te | t2,1x1 be | ", places(3, true));
    }

    @Test
    public void under_the_head_three_a_row_and_a_lone_last_one_stays_a_cell()
    {
        assertEquals("B0,0x2 ts | t2,0x1 te | t2,1x1 | t0,2x1 bs | t1,2x1 | t2,2x1 be | ", places(6, true));
        // Four: one under the head, a cell, the rest of its row empty, as the plain grid leaves it.
        assertEquals("B0,0x2 ts | t2,0x1 te | t2,1x1 | t0,2x1 bs | ", places(4, true));
        final List<ChatGalleryMosaic.Place> eight = ChatGalleryMosaic.places(8, true);
        assertTrue(eight.get(7).wide);
        assertEquals(1, eight.get(7).column);
        assertEquals(3, eight.get(7).row);
    }

    @Test
    public void fewer_than_three_and_the_other_days_are_the_plain_grid()
    {
        assertEquals("t0,0x1 ts bs | t1,0x1 | ", places(2, true));
        assertEquals("t0,0x1 ts | t1,0x1 | t2,0x1 te | t0,1x1 bs | t1,1x1 | ", places(5, false));
        assertEquals("t0,0x1 ts bs | t1,0x1 | t2,0x1 te be | ", places(3, false));
        assertTrue(ChatGalleryMosaic.places(0, true).isEmpty());
    }

    @Test
    public void the_gallery_puts_the_newest_day_in_the_mosaic()
    {
        final String gallery = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "ChatMediaGalleryActivity.java"));
        assertTrue(gallery.contains("finalList<ChatGalleryMosaic.Place>places=ChatGalleryMosaic.places("
                                    + "section.items.size(),newest);"));
        assertTrue(gallery.contains("newest=false;}returnout;}"));
        // The big tile and the two beside it as one entry the width of the grid; the others their columns.
        assertTrue(gallery.contains("finalEntryhead=newEntry(TYPE_MOSAIC,MOSAIC_IDS-section.day,trio[0].item,day);"));
        assertTrue(gallery.contains("return(entry.type==TYPE_TILE)?entry.span:COLUMNS;"));
        assertTrue(gallery.contains("finalintend=gap-(entry.column+entry.span)*gap/COLUMNS;"));
        // The head lays its tiles out: the big one at the start, the two others at the end.
        assertTrue(gallery.contains("finalintbig=Math.max(0,width-cell-gap);"));
        assertTrue(gallery.contains("tiles[2].layout(smallLeft,big-cell,smallLeft+cell,big);"));
        // A wide tile is a row high; a progress of a tile of the head draws it again.
        assertTrue(gallery.contains("finalinthigh=(wideGap>=0)?Math.max(0,(side-wideGap)/2):side;"));
        assertTrue(gallery.contains("if(holds(entries.get(i),id)){notifyItemChanged(i,PAYLOAD_PLAYBACK);}"));
        assertFalse(gallery.contains("privatestaticfinalintCOLUMNS=3;"));
    }
}
