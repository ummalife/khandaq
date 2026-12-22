package com.zoffcc.applications.trifa;

import android.content.res.Resources;
import android.graphics.RectF;

import org.khandaq.messenger.R;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (task 14, DESIGN-media-albums.md 1.2): the plates over the grid of an album and the marks of its cells, as
 * iOS places them (MediaAlbumTileView). The line of the album's progress (its bottom start corner, its words in at most
 * three fifths of the grid) and the time with its marks (its bottom end corner, where no caption holds it) are plates
 * over the grid. Nothing of a cell is drawn under a plate: the length of a video hides while a plate stands over it.
 * The mark in the middle of a cell (the sign of its state, a video's play glyph) goes above the plates under it, in the
 * middle of the part of the cell above them, where it fits, and is hidden where it does not; the cell still says its
 * state to TalkBack and acts on a tap (MediaAlbumUi.CellView). The play glyph is the largest of 36, 28 and 20 that
 * clears the length and the plates, one size in a row; where a cell is too small for both the length gives way. Only
 * the cells a plate stands over change. Pixels throughout; MediaAlbumUi draws by it.
 */
final class MediaAlbumPlates
{
    private MediaAlbumPlates()
    {
    }

    /** The sizes it works with, in pixels: the design's tokens. */
    static final class Sizes
    {
        /** The sides of the play glyph, largest first. */
        final int control;
        final int controlSmall;
        final int badge;
        /** What a glyph of 36 or 28 keeps from each edge of its cell. */
        final int margin;
        /** Between a mark and a plate, and around the length a mark clears. */
        final int gap;

        Sizes(final int control, final int controlSmall, final int badge, final int margin, final int gap)
        {
            this.control = control;
            this.controlSmall = controlSmall;
            this.badge = badge;
            this.margin = margin;
            this.gap = gap;
        }

        static Sizes of(final Resources res)
        {
            return new Sizes(res.getDimensionPixelSize(R.dimen.kq_size_control),
                             res.getDimensionPixelSize(R.dimen.kq_size_control_small),
                             res.getDimensionPixelSize(R.dimen.kq_size_badge),
                             res.getDimensionPixelSize(R.dimen.kq_space_8),
                             res.getDimensionPixelSize(R.dimen.kq_space_2));
        }
    }

    /** What a cell has over its picture, in its own space. */
    static final class Marks
    {
        /** The sign of its state in the middle, this wide and tall; 0 for none. */
        float stateWidth;
        float stateHeight;
        /** A video that is here, without a state: the play glyph in the middle. */
        boolean play;
        /** Where the length of its video stands (its top start corner); null for none. */
        @Nullable
        RectF length;
    }

    /** Where the marks of a cell go. */
    static final class Placed
    {
        /** Where its mark in the middle stands; null when it has none or a plate hides it. */
        @Nullable
        RectF mark;
        /** It has a mark in the middle and a plate hides it. */
        boolean markHidden;
        /** The side of its play glyph; 0 for none. */
        int playSide;
        /** Its length shows. */
        boolean lengthShown;
    }

    /**
     * Where the line of the album stands over a grid {@code width} by {@code height}: its words {@code across} wide and
     * {@code words} tall (shortened to three fifths of the grid), a bar under them for a share, 6 from the bottom and the
     * start edge, as the cells of iOS and the desktop have it.
     */
    static RectF line(final float width, final float height, final float across, final float words, final boolean bar,
                      final boolean rtl, final float density)
    {
        final float inset = 6 * density;
        final float padding = 6 * density;
        final float lineGap = 2 * density;
        final float plateWidth = across + 2 * padding;
        final float plateHeight = words + 2 * lineGap + (bar ? 2 * density + lineGap : 0f);
        final float left = rtl ? width - inset - plateWidth : inset;
        final float top = height - inset - plateHeight;
        return new RectF(left, top, left + plateWidth, top + plateHeight);
    }

    /** The room of the words of the line: three fifths of the grid, less the padding of its plate. */
    static float lineRoom(final float width, final float density)
    {
        return Math.max(0f, width * 3f / 5f - 2 * 6 * density);
    }

    /**
     * The marks of the cells at {@code cells} ({x, y, w, h} each, in the grid's space) under the {@code line} and the
     * {@code time} over the grid (null for none), in index order.
     */
    static Placed[] place(final int[][] cells, @Nullable final RectF line, @Nullable final RectF time,
                          final Marks[] marks, final Sizes sizes)
    {
        final int count = Math.min(cells.length, marks.length);
        final List<List<RectF>> plates = new ArrayList<>(count);
        final Map<String, Integer> rows = new HashMap<>();
        for (int i = 0; i < count; i++)
        {
            final List<RectF> over = platesOver(cells[i], line, time);
            plates.add(over);
            final int side = ownPlaySide(cells[i][2], cells[i][3], marks[i], over, sizes);
            if (side > 0)
            {
                rows.merge(rowOf(cells[i]), side, Math::min);
            }
        }
        final Placed[] placed = new Placed[count];
        for (int i = 0; i < count; i++)
        {
            final Integer side = rows.get(rowOf(cells[i]));
            placed[i] = placeIn(cells[i][2], cells[i][3], marks[i], plates.get(i), (side == null) ? 0 : side, sizes);
        }
        return placed;
    }

    /** The plates that stand over the cell {x, y, w, h}, in its own space. */
    static List<RectF> platesOver(final int[] cell, @Nullable final RectF line, @Nullable final RectF time)
    {
        final List<RectF> over = new ArrayList<>(2);
        final RectF bounds = new RectF(0, 0, cell[2], cell[3]);
        for (final RectF plate : new RectF[]{line, time})
        {
            if (plate == null)
            {
                continue;
            }
            final RectF mine = new RectF(plate);
            mine.offset(-cell[0], -cell[1]);
            if (RectF.intersects(mine, bounds))
            {
                over.add(mine);
            }
        }
        return over;
    }

    /** The cells of a row have the same top and height. */
    private static String rowOf(final int[] cell)
    {
        return cell[1] + ":" + cell[3];
    }

    /** The side of the play glyph a cell leaves room for by its length and the plates over it; 0 for no glyph. */
    static int ownPlaySide(final int width, final int height, final Marks marks, final List<RectF> plates,
                           final Sizes sizes)
    {
        if (!marks.play || (marks.stateWidth > 0))
        {
            return 0;
        }
        final RectF length = ((marks.length != null) && !under(plates, marks.length)) ? marks.length : null;
        return markSide(width, height, length, plates, sizes);
    }

    /**
     * The side of the play glyph in a cell {@code width} by {@code height}: the largest of 36, 28 and 20 that keeps
     * inside the cell, stands above the plates where one is over the middle, and clears the {@code length} with a gap,
     * so that both show. A length that no side clears gives way to the largest.
     */
    static int markSide(final int width, final int height, @Nullable final RectF length, final List<RectF> plates,
                        final Sizes sizes)
    {
        final List<Integer> inside = new ArrayList<>(3);
        for (final int side : new int[]{sizes.control, sizes.controlSmall})
        {
            if (side <= Math.min(width, height) - 2 * sizes.margin)
            {
                inside.add(side);
            }
        }
        inside.add(sizes.badge);
        Integer clearOfThePlates = null;
        for (final int side : inside)
        {
            final RectF mark = markFrame(side, side, width, height, plates, sizes.gap);
            if (mark == null)
            {
                continue;
            }
            if (clearOfThePlates == null)
            {
                clearOfThePlates = side;
            }
            if ((length == null) || !RectF.intersects(new RectF(mark.left - sizes.gap, mark.top - sizes.gap,
                                                                mark.right + sizes.gap, mark.bottom + sizes.gap),
                                                      length))
            {
                return side;
            }
        }
        return (clearOfThePlates != null) ? clearOfThePlates : inside.get(0);
    }

    /**
     * Where a mark {@code markWidth} by {@code markHeight} stands in a cell {@code width} by {@code height}: in the
     * middle; where a plate stands over the middle, in the middle of the part of the cell above every plate under it.
     * Null where it does not fit there.
     */
    @Nullable
    static RectF markFrame(final float markWidth, final float markHeight, final float width, final float height,
                           final List<RectF> plates, final float gap)
    {
        final RectF mark = new RectF((width - markWidth) / 2, (height - markHeight) / 2, (width + markWidth) / 2,
                                     (height + markHeight) / 2);
        if (!under(plates, mark))
        {
            return mark;
        }
        // The plates of the bottom corners stand side by side: the mark goes above the higher of those under it.
        float top = height;
        for (final RectF plate : plates)
        {
            if ((plate.left < mark.right) && (plate.right > mark.left))
            {
                top = Math.min(top, plate.top);
            }
        }
        final float free = top - 2 * gap;
        if (free < markHeight)
        {
            return null;
        }
        mark.offsetTo(mark.left, gap + (free - markHeight) / 2);
        return mark;
    }

    /** The marks of one cell {@code width} by {@code height}; its play glyph {@code rowSide} (0: its own). */
    static Placed placeIn(final int width, final int height, final Marks marks, final List<RectF> plates,
                          final int rowSide, final Sizes sizes)
    {
        final Placed placed = new Placed();
        if (marks.stateWidth > 0)
        {
            placed.mark = markFrame(marks.stateWidth, marks.stateHeight, width, height, plates, sizes.gap);
            placed.markHidden = placed.mark == null;
        }
        else if (marks.play)
        {
            placed.playSide = (rowSide > 0) ? rowSide : ownPlaySide(width, height, marks, plates, sizes);
            placed.mark = markFrame(placed.playSide, placed.playSide, width, height, plates, sizes.gap);
            placed.markHidden = placed.mark == null;
        }
        placed.lengthShown = (marks.length != null) && !under(plates, marks.length)
                             && ((placed.mark == null) || !RectF.intersects(placed.mark, marks.length));
        return placed;
    }

    static boolean under(final List<RectF> plates, final RectF frame)
    {
        for (final RectF plate : plates)
        {
            if (RectF.intersects(plate, frame))
            {
                return true;
            }
        }
        return false;
    }

    /**
     * What TalkBack says of a cell: what it is, and its state where it has one, which a plate may hide, after the
     * separator of the language ({@code join}).
     */
    static String spoken(final String kind, @Nullable final String state, final SpokenJoin join)
    {
        return (state == null) ? kind : kind + join.parts + state;
    }
}
