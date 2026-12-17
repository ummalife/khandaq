package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C05): the marks a bubble draws over a picture are the kit's glyphs in fixed-white on a round
 * plate of media-shade (ChatMediaHelper.glyphOnMediaPlate), as the play mark of an album's video stands on its plate:
 * the play mark over a video's frame (ChatFileBubbleHelper, ChatMediaHelper), Cancel and Retry of a transfer
 * (ChatTransferProgressHelper). No mark of the old icon font and no white at 80 % written out is left there. Unit tests
 * have no app resources, so the wiring is read in the source.
 */
public class MediaPlateGlyphsTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private static String source(final String name)
    {
        return BubbleTokens.read(JAVA + name + ".java");
    }

    private static int count(final String text, final String part)
    {
        int found = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + part.length()))
        {
            found++;
        }
        return found;
    }

    @Test
    public void the_plate_is_media_shade_round_with_a_white_glyph_of_the_kit()
    {
        final String helper = source("ChatMediaHelper");
        final int start = helper.indexOf("static Drawable glyphOnMediaPlate(final Context context, final int glyph)");
        assertTrue("the plate of a glyph", start >= 0);
        final String body = helper.substring(start, helper.indexOf("\n    }\n", start));
        assertTrue(body.contains("R.dimen.kq_size_control"));
        assertTrue(body.contains("R.dimen.kq_size_icon"));
        assertTrue(body.contains("plate.setShape(GradientDrawable.OVAL);"));
        assertTrue(body.contains("plate.setColor(AirUi.color(context, R.color.kq_media_shade));"));
        assertTrue(body.contains("DrawableCompat.setTint(mark, AirUi.color(context, R.color.kq_fixed_white));"));
        assertTrue(body.contains("layers.setLayerSize(1, icon, icon);"));
        assertTrue(body.contains("layers.setLayerGravity(1, Gravity.CENTER);"));
    }

    @Test
    public void the_play_mark_over_a_video_is_the_kits_play_on_the_plate()
    {
        final String play = "glyphOnMediaPlate(context, R.drawable.kq_ic_play_filled)";
        final String bubble = source("ChatFileBubbleHelper");
        assertTrue(bubble.contains("playOverlay.setImageDrawable(ChatMediaHelper." + play + ");"));
        final String helper = source("ChatMediaHelper");
        // KHANDAQ (W2): centred, never stretched over the preview (MediaPlayPlateTest).
        assertTrue(helper.contains("final android.graphics.drawable.Drawable playOverlay =\n"
                                   + "                centred(" + play + ");"));
        assertFalse("no mark of the old icon font", helper.contains("IconicsDrawable"));
        assertFalse(helper.contains("gmd_play_circle_filled"));
    }

    @Test
    public void cancel_and_retry_of_a_transfer_are_the_kits_x_and_rotate_on_the_plate()
    {
        final String transfer = source("ChatTransferProgressHelper");
        assertEquals("Cancel while it goes and while it waits to go", 2,
                     count(transfer, "ChatMediaHelper.glyphOnMediaPlate(context, R.drawable.kq_ic_x);"));
        assertEquals("Retry", 1,
                     count(transfer, "ChatMediaHelper.glyphOnMediaPlate(context, R.drawable.kq_ic_rotate_ccw);"));
        assertFalse("no mark of the old icon font", transfer.contains("IconicsDrawable"));
        assertFalse(transfer.contains("#CCFFFFFF"));
    }
}
