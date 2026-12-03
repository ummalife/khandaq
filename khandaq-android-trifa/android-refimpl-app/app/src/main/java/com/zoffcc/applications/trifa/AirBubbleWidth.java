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
     * The widest bubble: the smaller of 0.8 of the column, rounded down, and {@code bubbleMeasure} (520 at the default
     * message size, in proportion with a larger or smaller one); the tile beside it is not counted, only left its room
     * ({@code tileRoom}) where the column is too narrow for both. At the accessibility text sizes the whole column
     * between its margins.
     */
    static int widest(final int column, final int margin, final int tileRoom, final int bubbleMeasure,
                      final float fontScale)
    {
        final int room = Math.max(0, column - 2 * margin - tileRoom);
        if (fontScale >= WHOLE_COLUMN_FONT_SCALE)
        {
            return room;
        }
        return Math.min(room, Math.min(column * 4 / 5, bubbleMeasure));
    }

    /** {@code measure}, which is for a message {@code defaultSize} tall, for one {@code size} tall. */
    static int inProportion(final int measure, final float size, final float defaultSize)
    {
        return defaultSize > 0f ? Math.round(measure * (size / defaultSize)) : measure;
    }
}
