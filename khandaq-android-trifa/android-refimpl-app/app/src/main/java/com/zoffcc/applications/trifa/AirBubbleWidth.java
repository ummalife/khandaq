package com.zoffcc.applications.trifa;

/**
 * KHANDAQ (01.12.2026, #102): how wide a bubble may be (design/DESIGN.md, "Bubbles: the conversation on every client",
 * Sides and width). Pure, in pixels.
 */
final class AirBubbleWidth
{
    /** From this text size on there is no tile beside a bubble and the widest one is the whole column. */
    static final float WHOLE_COLUMN_FONT_SCALE = AirTranscript.TILE_COLUMN_FONT_SCALE;

    /** The size a message has by default, which the measure of a bubble is for. */
    static final int DEFAULT_MESSAGE_SIZE_DP = 16;

    /**
     * The share of the column the widest bubble takes, in thousandths: the token {@code ratio.bubble-width} (redesign
     * v2, 16.12.2026: 0.94; it was 0.8). Held here, as the paddings of a bubble are, so a row is measured without a
     * resource read; AirBubbleTokensTest holds it to the generated {@code kq_ratio_bubble_width}.
     */
    static final int COLUMN_SHARE_PER_MILLE = 940;

    private AirBubbleWidth()
    {
    }

    /**
     * The column of the conversation: the whole log, at any width (inbox #138, owner 04.12.2026), so ours stand at its
     * end edge and theirs at its start edge on a tablet and a phone on its side too, as in Telegram. It stopped at
     * {@code kq_size_text_measure} (760) in the middle of the log, and both sides stood in the middle there.
     */
    static int column(final int log)
    {
        return Math.max(0, log);
    }

    /**
     * The widest bubble: the smaller of its share ({@link #COLUMN_SHARE_PER_MILLE}), rounded down, of the column
     * between its margins (redesign v2, 17.12.2026: as the kit's 94% of the log inside its padding; it was of the
     * whole column), and {@code bubbleMeasure} (520 at the default message size, in proportion with a larger or
     * smaller one); the tile beside it is not counted, only left its room ({@code tileRoom}) where the column is too
     * narrow for both. At the accessibility text sizes the whole column between its margins.
     */
    static int widest(final int column, final int margin, final int tileRoom, final int bubbleMeasure,
                      final float fontScale)
    {
        final int inside = Math.max(0, column - 2 * margin);
        final int room = Math.max(0, inside - tileRoom);
        if (fontScale >= WHOLE_COLUMN_FONT_SCALE)
        {
            return room;
        }
        final int share = (int) ((long) inside * COLUMN_SHARE_PER_MILLE / 1000L);
        return Math.min(room, Math.min(share, bubbleMeasure));
    }

    /** {@code measure}, which is for a message {@code defaultSize} tall, for one {@code size} tall. */
    static int inProportion(final int measure, final float size, final float defaultSize)
    {
        return defaultSize > 0f ? Math.round(measure * (size / defaultSize)) : measure;
    }
}
