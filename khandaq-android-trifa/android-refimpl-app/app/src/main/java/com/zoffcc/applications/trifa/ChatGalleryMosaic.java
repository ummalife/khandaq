package com.zoffcc.applications.trifa;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * KHANDAQ (redesign v2, W4): where each tile of a day stands in Photos and videos, three columns wide. The newest day
 * is the kit's mosaic (.mm-large-grid): its first tile two columns and two rows, the next two beside it, then three a
 * row, the last one two columns wide where it would leave one cell of its row empty. Any other day, and a newest one
 * of fewer than {@link #LEAST} tiles, is the plain grid. The corners of a day's block are rounded where a tile stands
 * at them.
 */
final class ChatGalleryMosaic
{
    static final int COLUMNS = 3;
    /** The fewest tiles of a mosaic: the big one and the two beside it, so the column beside it is never empty. */
    static final int LEAST = 3;

    /** Where one tile stands. */
    static final class Place
    {
        /** The first tile of a mosaic: two columns and two rows. */
        final boolean big;
        /** Its column, 0 at the start; its row in its day's block, 0 at the top. */
        final int column;
        final int row;
        /** How many columns it takes: 2 for the big one and a wide last one, else 1. */
        final int span;
        /** A wide last tile: two columns, one row high. */
        final boolean wide;
        boolean topStart;
        boolean topEnd;
        boolean bottomStart;
        boolean bottomEnd;

        Place(final boolean big, final int column, final int row, final int span, final boolean wide)
        {
            this.big = big;
            this.column = column;
            this.row = row;
            this.span = span;
            this.wide = wide;
        }
    }

    private ChatGalleryMosaic()
    {
    }

    /** The places of {@code count} tiles of a day; {@code newest} for the newest day, which takes the mosaic. */
    static List<Place> places(final int count, final boolean newest)
    {
        if (count <= 0)
        {
            return Collections.emptyList();
        }
        return (newest && count >= LEAST) ? mosaic(count) : grid(count);
    }

    private static List<Place> grid(final int count)
    {
        final List<Place> out = new ArrayList<>(count);
        final int lastRowStart = ((count - 1) / COLUMNS) * COLUMNS;
        for (int i = 0; i < count; i++)
        {
            final Place place = new Place(false, i % COLUMNS, i / COLUMNS, 1, false);
            place.topStart = i == 0;
            place.topEnd = i == (COLUMNS - 1);
            place.bottomStart = i == lastRowStart;
            place.bottomEnd = (i == count - 1) && (count % COLUMNS == 0);
            out.add(place);
        }
        return out;
    }

    private static List<Place> mosaic(final int count)
    {
        final List<Place> out = new ArrayList<>(count);
        final Place big = new Place(true, 0, 0, 2, false);
        final Place upper = new Place(false, 2, 0, 1, false);
        final Place lower = new Place(false, 2, 1, 1, false);
        big.topStart = true;
        upper.topEnd = true;
        final int rest = count - LEAST;
        if (rest == 0)
        {
            big.bottomStart = true;
            lower.bottomEnd = true;
        }
        out.add(big);
        out.add(upper);
        out.add(lower);
        // Under them three a row; a last one that would leave a cell of its row empty takes two columns.
        final boolean widen = rest % COLUMNS == 2;
        final int lastRowStart = ((rest - 1) / COLUMNS) * COLUMNS;
        for (int j = 0; j < rest; j++)
        {
            final boolean last = j == rest - 1;
            final boolean wide = widen && last;
            final Place place = new Place(false, j % COLUMNS, 2 + j / COLUMNS, wide ? 2 : 1, wide);
            place.bottomStart = j == lastRowStart;
            place.bottomEnd = last && (wide || rest % COLUMNS == 0);
            out.add(place);
        }
        return out;
    }
}
