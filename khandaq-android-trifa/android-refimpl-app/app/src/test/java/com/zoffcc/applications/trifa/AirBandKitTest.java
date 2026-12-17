package com.zoffcc.applications.trifa;

import org.junit.Test;

import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C12): the in-app band as the kit's banner draws it: the phone's card radius with a hairline
 * round it (it holds where the shadow does not show, on the dark grounds), and a visible close on the end that puts
 * the band away as the swipe up and TalkBack's dismiss do. What a tap opens, the swipe, the hold under a finger and
 * the words TalkBack says stay as they were. Views of the app need its resources, which unit tests lack, so the
 * sources are read.
 */
public class AirBandKitTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";

    @Test
    public void the_ground_has_the_card_radius_and_a_hairline_in_every_state()
    {
        final String ground = read(RES + "drawable/air_band_bg.xml");
        assertEquals(2, count(ground, "<corners android:radius=\"@dimen/kq_radius_card_phone\" />"));
        assertEquals(2, count(ground, "android:width=\"@dimen/kq_stroke_hairline\"\n"
                                      + "                android:color=\"?attr/kqLine\" />"));
        assertTrue(ground.contains("<solid android:color=\"?attr/kqRaised\" />"));
        assertTrue(ground.contains("<solid android:color=\"?attr/kqSunken\" />"));
        assertFalse(ground.contains("kq_radius_sheet"));
        // The focus ring follows the same corners.
        final String focus = read(RES + "drawable/air_band_fg_focus.xml");
        assertTrue(focus.contains("<corners android:radius=\"@dimen/kq_radius_card_phone\" />"));
        assertFalse(focus.contains("kq_radius_sheet"));
    }

    @Test
    public void a_visible_close_on_the_end_puts_the_band_away()
    {
        final String view = bare(read(JAVA + "AirBandView.java"));
        final int words = view.indexOf("addView(words,wordsParams);");
        final int close = view.indexOf("finalImageButtonclose=newImageButton(context,null,0,"
                                       + "R.style.Widget_KQ_Air_IconButton);");
        final int added = view.indexOf("addView(close,closeParams);");
        assertTrue("after the words, on the end", words > 0 && close > words && added > close);
        assertTrue(view.contains("close.setImageResource(R.drawable.kq_ic_x);"));
        assertTrue(view.contains("close.setContentDescription(context.getString(R.string.air_band_dismiss));"));
        assertTrue(view.contains("close.setOnClickListener(v->listener.onBandDismiss());"));
        assertTrue("a target of 48", view.contains(
                "finalinttarget=res.getDimensionPixelSize(R.dimen.kq_size_target_android);"));
        assertTrue(view.contains("finalLayoutParamscloseParams=newLayoutParams(target,target);"));
        assertTrue(view.contains("setPaddingRelative(pad,pad,res.getDimensionPixelSize(R.dimen.kq_space_4),pad);"));
        // The rest of the band is as it was: one button for TalkBack with its dismiss, the swipe up, the hold.
        assertTrue(view.contains("AccessibilityNodeInfoCompat.ACTION_DISMISS,putAway"));
        assertTrue(view.contains("elseif(dy<-dismissDistance){listener.onBandDismiss();}"));
        assertTrue(view.contains("listener.onBandHeld(true);"));
    }

    @Test
    public void the_tile_is_the_tile_of_a_row()
    {
        final String view = bare(read(JAVA + "AirBandView.java"));
        assertTrue(view.contains("finalintside=res.getDimensionPixelSize(R.dimen.kq_size_tile_row);"
                                 + "addView(tile,newLayoutParams(side,side));"));
        assertFalse(view.contains("kq_size_tile_phone"));
    }

    private static int count(final String text, final String part)
    {
        int n = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + 1))
        {
            n++;
        }
        return n;
    }
}
