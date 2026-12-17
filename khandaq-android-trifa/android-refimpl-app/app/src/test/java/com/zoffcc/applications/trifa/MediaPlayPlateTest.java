package com.zoffcc.applications.trifa;

import android.app.Application;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (W2): the play plate of a video that has no frame to show stands at its own size in the middle of the
 * preview: the preview's crop (Glide's centerCrop, the ImageView's scale type) stretched it over the whole preview.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class MediaPlayPlateTest
{
    @Test
    public void the_plate_keeps_its_size_in_the_middle_of_any_box()
    {
        final GradientDrawable plate = new GradientDrawable();
        plate.setSize(36, 36);
        final Drawable centred = ChatMediaHelper.centred(plate);
        assertEquals("no size of its own: the view lays it over its box", -1, centred.getIntrinsicWidth());
        assertEquals(-1, centred.getIntrinsicHeight());
        centred.setBounds(0, 0, 200, 100);
        assertEquals(new Rect(82, 32, 118, 68), plate.getBounds());
        centred.setBounds(10, 20, 50, 60);
        assertEquals(new Rect(12, 22, 48, 58), plate.getBounds());
    }

    @Test
    public void the_preview_without_a_frame_shows_it_as_it_is()
    {
        // The whole source: a brace in a comment of bindVideoPreview cuts ChatPinsTest.body short.
        final String bind = ChatPinsTest.bare(ChatPinsTest.read(
                "src/main/java/com/zoffcc/applications/trifa/ChatMediaHelper.java"));
        assertTrue(bind.contains("playOverlay=centred(glyphOnMediaPlate(context,R.drawable.kq_ic_play_filled));"));
        assertTrue(bind.contains("GlideApp.with(context).clear(previewImage);previewImage.setImageDrawable(playOverlay);"));
        assertFalse(bind.contains("load(playOverlay)"));
    }
}
