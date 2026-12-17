package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C05): the thumbnails of the attachment sheet stand the kit's media gap apart, across and down,
 * with nothing at the grid's outer edges and every column as wide as the others; the cell's own 1 of margin went.
 */
public class MediaGridGapsTest
{
    @Test
    public void neighbours_stand_the_gap_apart_and_the_edges_give_up_nothing()
    {
        for (final int gap : new int[]{3, 7, 8, 11})
        {
            for (final int columns : new int[]{1, 3, 4})
            {
                int taken = -1;
                for (int column = 0; column < columns; column++)
                {
                    final int[] sides = MediaGridGaps.across(column, columns, gap);
                    if (column == 0)
                    {
                        assertEquals("start of the row", 0, sides[0]);
                    }
                    else
                    {
                        assertEquals("between two cells", gap, taken + sides[0]);
                    }
                    if (column == columns - 1)
                    {
                        assertEquals("end of the row", 0, sides[1]);
                    }
                    // Every column gives up the same, within a pixel of rounding.
                    assertTrue(Math.abs(sides[0] + sides[1] - (gap * (columns - 1)) / columns) <= 1);
                    taken = sides[1];
                }
            }
        }
    }

    @Test
    public void the_sheet_takes_the_gap_and_its_cells_no_margin() throws IOException
    {
        final String adapter = new String(Files.readAllBytes(
                Paths.get("src/main/java/com/zoffcc/applications/trifa/MediaGridAdapter.java")), StandardCharsets.UTF_8);
        assertTrue(adapter.contains("new MediaGridGaps(list.getResources().getDimensionPixelSize(R.dimen.kq_spacing_media_gap))"));
        final String cell = new String(Files.readAllBytes(Paths.get("src/main/res/layout/item_media_grid.xml")),
                                       StandardCharsets.UTF_8);
        assertFalse(cell.contains("android:layout_margin=\"1dp\""));
    }
}
