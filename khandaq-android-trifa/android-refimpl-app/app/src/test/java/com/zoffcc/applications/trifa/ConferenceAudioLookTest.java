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
 * KHANDAQ (redesign v2, C07): the old audio conference with push to talk takes the nearest base components: the
 * surface, the conference's dot and name, thin levels without "Out" and "In", the kit's glyphs, Push to talk the page's
 * main action (accent, live-fill while you talk), the player and the volume named to TalkBack; every id and what each
 * control does are kept.
 */
public class ConferenceAudioLookTest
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
        return layout.substring(layout.lastIndexOf('<', at), layout.indexOf('>', at));
    }

    @Test
    public void the_screen_is_the_nearest_base_and_keeps_its_ids() throws IOException
    {
        final String layout = read(RES + "layout/activity_conference_audio.xml");
        for (final String id : new String[]{"toolbar", "drawer_container", "ml_icon", "ml_status_icon", "ml_maintext",
                                            "audio_bar_in", "audio_bar_out", "group_audio_device_icon",
                                            "group_audio_send_icon", "group_audio_player_icon",
                                            "AudioGroupPushToTalkButton", "group_video_box_right_volumeslider_01",
                                            "group_volume_slider_seekbar"})
        {
            view(layout, id);
        }
        assertEquals(2, layout.split("android:background=\"\\?attr/kqSurface\"", -1).length - 1);
        assertFalse(layout.contains("android:text=\"Out\""));
        assertFalse(layout.contains("android:text=\"In\""));
        assertFalse(layout.contains("textSize"));
        assertFalse(layout.contains("@color/md_"));
        assertFalse(layout.contains("tg_chat_header_bg"));
        assertFalse(layout.contains("friend_list_conf_av_round_bg"));
        assertTrue(view(layout, "ml_maintext").contains("@style/TextAppearance.KQ.Air.BodyStrong"));
        assertTrue(view(layout, "ml_icon").contains("android:src=\"@drawable/air_bg_dot\""));
        // Push to talk: the main action, its words in the button's type.
        final String talk = view(layout, "AudioGroupPushToTalkButton");
        assertTrue(talk.contains("android:background=\"@drawable/air_bg_push_to_talk\""));
        assertTrue(talk.contains("android:textColor=\"@color/air_push_to_talk_text\""));
        assertTrue(talk.contains("@style/TextAppearance.KQ.Button"));
        final String ground = read(RES + "drawable/air_bg_push_to_talk.xml");
        assertTrue(ground.contains("<item android:state_activated=\"true\">"));
        assertTrue(ground.contains("?attr/kqLiveFill"));
        assertTrue(ground.contains("?attr/kqAccent"));
        // Names to TalkBack; the indicators and the levels are left out.
        assertTrue(view(layout, "group_audio_player_icon").contains(
                "android:contentDescription=\"@string/conference_audio_activity_player_name\""));
        assertTrue(view(layout, "group_volume_slider_seekbar").contains(
                "android:contentDescription=\"@string/air_conference_volume\""));
        for (final String id : new String[]{"audio_bar_in", "audio_bar_out", "group_audio_device_icon",
                                            "group_audio_send_icon"})
        {
            assertTrue(id, view(layout, id).contains("android:importantForAccessibility=\"no\""));
        }
        assertTrue(read(RES + "values/strings_air_calls.xml").contains(
                "<string name=\"air_conference_volume\">Volume</string>"));
    }

    @Test
    public void the_controls_do_what_they_did_with_the_kit_glyphs() throws IOException
    {
        final String activity = read(JAVA + "ConferenceAudioActivity.java");
        assertFalse(activity.contains("IconicsDrawable"));
        assertFalse(activity.contains("button_audio_round_bg"));
        assertFalse(activity.contains("circle_green"));
        assertFalse(activity.contains("circle_red"));
        // Push to talk still talks while held: the state shows as activated.
        assertTrue(activity.contains("AudioGroupPushToTalkButton.setOnTouchListener(new View.OnTouchListener()"));
        assertTrue(activity.contains("AudioGroupPushToTalkButton.setActivated(true);\n"
                                     + "                        AudioGroupPushToTalkButton.setText("
                                     + "getString(R.string.ConferenceAudioActivity_18));\n"
                                     + "                        push_to_talk_active = true;"));
        assertTrue(activity.contains("AudioGroupPushToTalkButton.setActivated(false);\n"
                                     + "                        AudioGroupPushToTalkButton.setText("
                                     + "getString(R.string.ConferenceAudioActivity_17));\n"
                                     + "                        push_to_talk_active = false;"));
        // The player opens on a click as it did on a lift.
        assertTrue(activity.contains("group_audio_player_icon.setOnClickListener(v -> {"));
        assertTrue(activity.contains("new Intent(group_audio_player_icon.getContext(), ConfGroupAudioPlayer.class);"));
        assertTrue(activity.contains("player.putExtra(\"conf_id\", conf_id);"));
        assertFalse(activity.contains("group_audio_player_icon.setOnTouchListener"));
        // The kit's glyphs in colours of the palette in force, and the dot's state in words.
        assertTrue(activity.contains(
                "show_glyph(group_audio_send_icon, R.drawable.kq_ic_audio_lines, R.color.kq_live);"));
        assertTrue(activity.contains(
                "show_glyph(group_audio_send_icon, R.drawable.kq_ic_circle_alert, R.color.kq_danger);"));
        assertTrue(activity.contains(
                "show_glyph(group_audio_device_icon, R.drawable.kq_ic_headphones, R.color.kq_ink_2);"));
        assertTrue(activity.contains(
                "show_glyph(group_audio_device_icon, R.drawable.kq_ic_bluetooth, R.color.kq_ink_2);"));
        assertTrue(activity.contains("show_connection(is_conference_active(conf_id));"));
        assertTrue(activity.contains("getString(connected ? R.string.group_info_connection_connected"));
    }
}
