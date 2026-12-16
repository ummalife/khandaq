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
 * KHANDAQ (redesign v2, C07): the call screen's controls as the kit draws them: the call ground, the controls on
 * call-control and call-control-on with the glyph in the ground's colour while on, 60 circles on a call and 64 while
 * it rings, With video a neutral control and not a second green one, and the words under the circles in the caption
 * medium. Every id, word and handler stays (CallVideoAnyCallWiringTest).
 */
public class CallControlsLookTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";

    private static String read(final String path) throws IOException
    {
        return new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8);
    }

    /** The attributes of the view with this id, up to the end of its start tag. */
    private static String view(final String layout, final String id)
    {
        final int at = layout.indexOf("android:id=\"@+id/" + id + "\"");
        assertTrue("missing: " + id, at >= 0);
        final int start = layout.lastIndexOf('<', at);
        final int end = layout.indexOf('>', at);
        return layout.substring(start, end);
    }

    private static int count(final String text, final String what)
    {
        int n = 0;
        for (int i = text.indexOf(what); i >= 0; i = text.indexOf(what, i + what.length()))
        {
            n++;
        }
        return n;
    }

    @Test
    public void the_screen_stands_on_the_call_ground() throws IOException
    {
        final String layout = read(RES + "layout/activity_calling.xml");
        assertTrue(view(layout, "calling_activity_top_viewgroup")
                           .contains("android:background=\"?attr/kqCallGround\""));
        assertFalse(layout.contains("kqLockTop"));
        assertTrue(read(JAVA + "CallingActivity.java").contains("AirUi.color(this, R.color.kq_call_ground)"));
    }

    @Test
    public void a_call_has_60_circles_and_a_ringing_one_64() throws IOException
    {
        final String layout = read(RES + "layout/activity_calling.xml");
        for (final String id : new String[]{"mute_button", "audio_speaker_button", "camera_switch_button",
                                            "camera_toggle_button", "misc_button", "decline_button"})
        {
            assertTrue(id, view(layout, id).contains("android:layout_width=\"@dimen/kq_size_call_button\""));
            assertTrue(id, view(layout, id).contains("android:layout_height=\"@dimen/kq_size_call_button\""));
        }
        for (final String id : new String[]{"air_call_answer_video_button", "accept_button"})
        {
            assertTrue(id, view(layout, id).contains("android:layout_width=\"@dimen/kq_size_call_button_incoming\""));
            assertTrue(id, view(layout, id).contains("android:layout_height=\"@dimen/kq_size_call_button_incoming\""));
        }
        assertTrue(read(JAVA + "CallingActivity.java").contains("call_stage.setRinging(ringing);"));
        final String stage = read(JAVA + "AirCallStageController.java");
        assertTrue(stage.contains("final int side = twoRows ? tapSide : (ringing ? ringSide : callSide);"));
        assertTrue(stage.contains("callSide = res.getDimensionPixelSize(R.dimen.kq_size_call_button);"));
        assertTrue(stage.contains("ringSide = res.getDimensionPixelSize(R.dimen.kq_size_call_button_incoming);"));
        assertTrue(stage.contains("tapSide = res.getDimensionPixelSize(R.dimen.kq_size_target_android);"));
        assertEquals("60dp", dimen("kq_size_call_button"));
        assertEquals("64dp", dimen("kq_size_call_button_incoming"));
    }

    private static String dimen(final String name) throws IOException
    {
        final String dimens = read(RES + "values/kq_dimens.xml");
        final String tag = "<dimen name=\"" + name + "\">";
        final int at = dimens.indexOf(tag);
        assertTrue(name, at >= 0);
        return dimens.substring(at + tag.length(), dimens.indexOf('<', at + tag.length()));
    }

    @Test
    public void with_video_is_a_neutral_control_and_answer_alone_is_green() throws IOException
    {
        final String layout = read(RES + "layout/activity_calling.xml");
        assertTrue(view(layout, "air_call_answer_video_button").contains("@drawable/air_call_bg_switch"));
        assertTrue(view(layout, "accept_button").contains("@drawable/air_call_bg_answer"));
        assertEquals(1, count(layout, "@drawable/air_call_bg_answer"));
        assertTrue(view(layout, "decline_button").contains("@drawable/air_bg_call_decline"));
    }

    @Test
    public void a_control_is_call_control_at_rest_and_call_control_on_while_on() throws IOException
    {
        final String circle = read(RES + "drawable/air_call_bg_switch.xml");
        assertEquals(2, count(circle, "?attr/kqCallControlOn"));
        assertEquals(2, count(circle, "?attr/kqCallControl\""));
        assertFalse(circle.contains("kqMediaControl"));
        final String glyph = read(RES + "color/air_call_switch_glyph.xml");
        assertTrue(glyph.contains("<item android:color=\"?attr/kqCallGround\" android:state_activated=\"true\" />"));
        assertTrue(glyph.contains("<item android:color=\"?attr/kqFixedWhite\" />"));
    }

    /** Large text: the controls of a call two to a row, the rule AirCallStage's, the row AirCallControlRow. */
    @Test
    public void large_text_puts_the_controls_two_to_a_row() throws IOException
    {
        final String layout = read(RES + "layout/activity_calling.xml");
        assertTrue(layout.contains("<com.zoffcc.applications.trifa.AirCallControlRow\n"
                                   + "            android:id=\"@+id/bottom\""));
        final String stage = read(JAVA + "AirCallStageController.java");
        assertTrue(stage.contains("AirCallStage.controlsInTwoRows(ringing, widest, LABEL_MIN_SHARE, "
                                  + "inner / (float) shown)"));
        assertTrue(stage.contains("row.setColumns(twoRows ? 2 : 0);"));
    }

    @Test
    public void the_words_under_the_circles_are_caption_medium() throws IOException
    {
        final String layout = read(RES + "layout/activity_calling.xml");
        final String row = layout.substring(layout.indexOf("android:id=\"@+id/bottom\""));
        assertEquals(7, count(row, "@style/TextAppearance.KQ.Air.CaptionMedium"));
        assertFalse(row.contains("@style/TextAppearance.KQ.Caption\""));
    }
}
