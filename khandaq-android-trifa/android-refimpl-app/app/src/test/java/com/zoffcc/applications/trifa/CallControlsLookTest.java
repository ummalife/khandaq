package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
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
                                            "misc_button", "decline_button"})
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

    /**
     * The kit's top bar: 54 high, Flip at its end as a glyph alone (tap size, its word on a long press, "Flip camera"
     * to TalkBack, the same click), hidden in picture in picture; your own picture keeps clear of it.
     */
    /**
     * C07 (W6): the kit's minimise (its chevron down) at the start of the top bar: the call goes on in picture in picture, as leaving
     * the screen does; no button on a device without it. The kit's gear is kit-only (DECISIONS): Settings, Calls is a
     * section of the Settings tab and acts on the next call, and the speaker is in the row already.
     */
    @Test
    public void minimise_stands_at_the_start_of_the_top_bar() throws IOException
    {
        final String layout = read(RES + "layout/activity_calling.xml");
        final String minimise = view(layout, "air_call_minimize_button");
        assertTrue(minimise.contains("android:layout_gravity=\"start|center_vertical\""));
        assertTrue(minimise.contains("android:layout_width=\"@dimen/kq_size_target_android\""));
        assertTrue(minimise.contains("android:src=\"@drawable/kq_ic_chevron_down\""));
        assertTrue(minimise.contains("android:contentDescription=\"@string/air_call_minimize\""));
        assertTrue(minimise.contains("android:tooltipText=\"@string/air_call_minimize\""));
        assertTrue(minimise.contains("app:tint=\"?attr/kqCallInk2\""));
        assertTrue("inside the top bar", layout.indexOf("air_call_minimize_button") > layout.indexOf("air_call_top_bar")
                                          && layout.indexOf("air_call_minimize_button") < layout.indexOf("air_call_brand"));
        assertFalse("no gear", layout.contains("kq_ic_settings"));

        final String activity = read(JAVA + "CallingActivity.java");
        assertTrue(activity.contains("minimize.setVisibility(canEnterPip() ? View.VISIBLE : View.GONE);"));
        assertTrue(activity.contains("minimize.setOnClickListener(v -> enterPipIfPossible());"));
        assertTrue(activity.contains("getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)"));
        // Picture in picture hides the top bar with the rest.
        assertTrue(activity.contains("R.id.air_call_title_line, R.id.air_call_link_row, R.id.air_call_top_bar"));

        final java.io.File[] folders = new java.io.File(RES).listFiles();
        assertNotNull(folders);
        int languages = 0;
        for (final java.io.File folder : folders)
        {
            final java.io.File strings = new java.io.File(folder, "strings_air_calls.xml");
            if (strings.isFile())
            {
                languages++;
                assertTrue(folder.getName(), read(strings.getPath()).contains("<string name=\"air_call_minimize\">"));
            }
        }
        assertEquals(37, languages);
    }

    @Test
    public void flip_stands_at_the_end_of_the_top_bar() throws IOException
    {
        final String layout = read(RES + "layout/activity_calling.xml");
        final String flip = view(layout, "camera_toggle_button");
        assertTrue(flip.contains("android:layout_width=\"@dimen/kq_size_target_android\""));
        assertTrue(flip.contains("android:contentDescription=\"@string/air_call_flip_camera\""));
        assertTrue(flip.contains("android:tooltipText=\"@string/air_call_flip\""));
        assertTrue(layout.contains("android:id=\"@+id/air_call_camera_column\"\n"
                                   + "                android:layout_width=\"wrap_content\"\n"
                                   + "                android:layout_height=\"wrap_content\"\n"
                                   + "                android:layout_gravity=\"end|center_vertical\">"));
        final String activity = read(JAVA + "CallingActivity.java");
        assertTrue(activity.contains("R.id.air_call_title_line, R.id.air_call_link_row, R.id.air_call_top_bar"));
        // Task 58: Flip only where the device has a camera on each side.
        assertTrue(activity.contains("final boolean flip = !ringing && !Callstate.audio_call && "
                                     + "CameraWrapper.cameraEachSide();"));
        assertTrue(activity.contains("show_control(R.id.air_call_camera_column, camera_toggle_button, flip);"));
        assertTrue(activity.contains("camera_toggle_button.setOnClickListener(v -> {"));
        assertTrue(read(JAVA + "AirCallStageController.java").contains("if (shown(topBar))"));
        assertTrue(view(layout, "air_call_top_bar").contains("android:minHeight=\"@dimen/kq_size_call_top\""));
    }

    /** The mark and the word in the middle of the top bar, call-mark and call-ink, a decoration TalkBack skips. */
    @Test
    public void the_top_bar_carries_the_mark_and_the_word() throws IOException
    {
        final String layout = read(RES + "layout/activity_calling.xml");
        final String brand = layout.substring(layout.indexOf("android:id=\"@+id/air_call_brand\""),
                                              layout.indexOf("android:id=\"@+id/air_call_camera_column\""));
        assertTrue(brand.contains("android:importantForAccessibility=\"noHideDescendants\""));
        assertTrue(brand.contains("android:src=\"@drawable/kq_brand_mark\""));
        assertTrue(brand.contains("app:tint=\"?attr/kqCallMark\""));
        assertTrue(brand.contains("android:text=\"@string/app_name\""));
        assertTrue(brand.contains("android:textColor=\"?attr/kqCallInk\""));
    }

    /** The name and the state in the call's type and inks; the link in call-link while it is up. */
    @Test
    public void the_words_of_the_call_take_its_type_and_inks() throws IOException
    {
        final String layout = read(RES + "layout/activity_calling.xml");
        final String head = layout.substring(layout.indexOf("android:id=\"@+id/air_call_name\""),
                                             layout.indexOf("android:id=\"@+id/air_call_link_row\""));
        assertTrue(head.contains("@style/TextAppearance.KQ.Call.Name"));
        assertTrue(head.contains("@style/TextAppearance.KQ.Call.State"));
        assertTrue(head.contains("android:textColor=\"?attr/kqCallInk\""));
        assertTrue(head.contains("android:textColor=\"?attr/kqCallInk2\""));
        assertFalse(head.contains("kqFixedWhite"));
        assertTrue(read(JAVA + "AirCallStageController.java")
                           .contains("linkMark.setColors(R.color.kq_call_link, R.color.kq_call_ink_2);"));
        final String activity = read(JAVA + "CallingActivity.java");
        assertTrue(activity.contains("call_link_text.setTextColor(call_link_mark.color());"));
        // The timer keeps the state's type and ink: only its figures turn tabular.
        assertFalse(activity.contains("right_left_text_1.setTextAppearance("));
        assertFalse(activity.contains("right_left_text_1.setTextColor("));
        assertTrue(activity.contains("right_left_text_1.setFontFeatureSettings(timer ? \"tnum\" : null);"));
    }

    /** The person by the kit: min(48 % of the width, 190 dp), corners 28 %; the link bare in the middle. */
    @Test
    public void the_person_and_the_link_in_the_middle() throws IOException
    {
        final String stage = read(JAVA + "AirCallStageController.java");
        assertTrue(stage.contains("AirCallStage.avatarDp(stage.getWidth() / density, largeText)"));
        assertTrue(stage.contains(
                "tile.setCornerRadius(side * ResourcesCompat.getFloat(tile.getResources(), R.dimen.kq_ratio_call_portrait_corner));"));
        assertTrue(stage.contains("sizePersonTile(avatar, side);"));
        assertTrue(stage.contains("final Drawable link = middle ? null : linkChip;"));
    }

    /**
     * The kit's video card: the big picture in the head zone 10 in from its sides, corners 18, call-tile under it;
     * your own picture inside it; the header at its top start over call-ground, the name and the state on one line.
     */
    @Test
    public void with_a_picture_the_big_one_is_a_card() throws IOException
    {
        final String stage = read(JAVA + "AirCallStageController.java");
        assertTrue(stage.contains("cardInset = res.getDimensionPixelSize(R.dimen.kq_space_10);"));
        assertTrue(stage.contains("cardRadius = res.getDimension(R.dimen.kq_radius_call_tile);"));
        assertTrue(stage.contains("cardGround = new ColorDrawable(AirUi.color(activity, R.color.kq_call_tile));"));
        assertTrue(stage.contains("final int ground = AirUi.color(activity, R.color.kq_call_ground);"));
        assertTrue(stage.contains("AirCallStage.videoCard(middle, pictureInPicture, scratch.left, scratch.top, "
                                  + "scratch.right,"));
        assertTrue(stage.contains("AirCallStage.ownArea(w, h, card.left, card.top, w - card.right, "
                                  + "h - card.bottom, gap)"));
        assertTrue(stage.contains("setFrame(view, card.width(), card.height());"));
        assertTrue(stage.contains("AirCallStage.selfSize(bigW, bigH, density, frameW, frameH);"));
        assertTrue(stage.contains("placeTitle(!middle);"));
        // Picture in picture: an audio call shows the person's tile alone, a video call its picture alone.
        assertTrue(stage.contains("placeForPictureInPicture(middle);"));
        assertTrue(stage.contains("setVisible(head, !pictureInPicture || middle);"));
        assertFalse(read(JAVA + "CallingActivity.java").contains("R.id.air_call_head,"));
        assertTrue(stage.contains("onCard ? R.style.TextAppearance_KQ_Air_BodyStrong"));
        assertTrue(stage.contains("onCard ? R.style.TextAppearance_KQ_Body"));
        final String layout = read(RES + "layout/activity_calling.xml");
        final String line = layout.substring(layout.indexOf("android:id=\"@+id/air_call_title_line\""),
                                             layout.indexOf("android:id=\"@+id/air_call_link_row\""));
        assertTrue(line.contains("android:id=\"@+id/air_call_name\""));
        assertTrue(line.contains("android:id=\"@+id/right_left_text_1\""));
        final String ground = read(RES + "drawable/air_call_tile_ground.xml");
        assertTrue(ground.contains("android:color=\"?attr/kqCallTile\""));
        assertFalse(ground.contains("kqLockBottom"));
        // Your own picture's corners: call-self, on its box, its ground and its hairline.
        assertTrue(stage.contains("radius = res.getDimension(R.dimen.kq_radius_call_self);"));
        assertTrue(ground.contains("android:radius=\"@dimen/kq_radius_call_self\""));
        assertTrue(read(RES + "drawable/air_call_tile_border.xml")
                           .contains("android:radius=\"@dimen/kq_radius_call_self\""));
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
        // Microphone, Speaker, Camera, With video, Answer, End (Flip went to the top bar).
        assertEquals(6, count(row, "@style/TextAppearance.KQ.Air.CaptionMedium"));
        assertFalse(row.contains("@style/TextAppearance.KQ.Caption\""));
    }

    /**
     * The wait for a call is the kit's {@code waiting}: the call screen's ground and night resources, its top bar with
     * the mark and the word, the person's tile at its size with the photo loaded as on a call (one helper), the name
     * and the words in the call's type and inks, what the app did in the secondary ink, no clock; Cancel the wide pill
     * of call-control with its words, keeping its id and its click.
     */
    @Test
    public void the_wait_is_the_kit_waiting() throws IOException
    {
        final String layout = read(RES + "layout/activity_calling_waiting.xml");
        assertTrue(layout.contains("android:background=\"?attr/kqCallGround\""));
        assertTrue(layout.contains("android:minHeight=\"@dimen/kq_size_call_top\""));
        assertTrue(layout.contains("android:src=\"@drawable/kq_brand_mark\""));
        assertTrue(layout.contains("app:tint=\"?attr/kqCallMark\""));
        assertTrue(view(layout, "call_waiting_friend_name").contains("@style/TextAppearance.KQ.Call.Name"));
        assertTrue(view(layout, "call_waiting_friend_name").contains("?attr/kqCallInk"));
        assertTrue(view(layout, "call_waiting_text").contains("@style/TextAppearance.KQ.Call.State"));
        assertTrue(view(layout, "call_waiting_text").contains("?attr/kqCallInk2"));
        assertTrue(view(layout, "call_waiting_detail").contains("?attr/kqInk2"));
        assertTrue(view(layout, "call_waiting_person").contains("FrameLayout"));
        assertFalse(layout.contains("kq_ic_clock"));
        assertFalse(layout.contains("kqLockTop"));
        assertFalse(layout.contains("kqFixedWhite"));
        final String cancel = view(layout, "decline_waiting_button");
        assertTrue(cancel.startsWith("<TextView"));
        assertTrue(cancel.contains("android:background=\"@drawable/air_bg_call_pill\""));
        assertTrue(cancel.contains("android:text=\"@string/air_call_cancel\""));
        assertTrue(cancel.contains("android:minHeight=\"@dimen/kq_size_target_android\""));
        final String pill = read(RES + "drawable/air_bg_call_pill.xml");
        assertTrue(pill.contains("?attr/kqCallControl"));
        assertTrue(pill.contains("@dimen/kq_radius_button_android"));

        final String activity = read(JAVA + "CallingWaitingActivity.java");
        assertTrue(activity.contains("getDelegate().setLocalNightMode(AppCompatDelegate.MODE_NIGHT_YES);"));
        assertTrue(activity.contains("TextView decline_waiting_button = null;"));
        assertTrue(activity.contains("AirUi.markAsButton(decline_waiting_button);"));
        assertTrue(activity.contains("decline_waiting_button.setOnClickListener(v -> {"));
        assertTrue(activity.contains("AirCallStageController.loadPersonPhoto(this, tile, key, () -> tile == person);"));
        assertTrue(activity.contains(
                "AirCallStage.avatarDp(configuration.screenWidthDp, configuration.fontScale > 1f)"));
        assertTrue(activity.contains("AirCallStageController.sizePersonTile(person, side);"));
        assertTrue(read(JAVA + "AirCallStageController.java").contains(
                "loadPersonPhoto(activity, tile, key, () -> (tile == avatar) && key.equals(avatarKey));"));
    }
}
