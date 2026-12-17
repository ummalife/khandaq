package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C07): a group's live video in the panel over its chat takes the kit's group call (frame
 * {@code single}): call-ground, two tiles of call-tile with corners 18 and their names at the bottom start, the call's
 * circles with the kit's glyphs and their words, Next only with two senders, the sender's name instead of
 * "streams:N"; every id and what each control does are kept, now on a click, each control named to TalkBack.
 */
public class AirGroupVideoPanelTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";

    private static String read(final String path) throws IOException
    {
        return new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8);
    }

    /** The panel's subtree of the group's layout. */
    private static String panel() throws IOException
    {
        final String layout = read(RES + "layout/activity_group_message_list.xml");
        final int start = layout.indexOf("android:id=\"@+id/ngc_video_view_container\"");
        final int end = layout.indexOf("android:id=\"@+id/ml_fragment\"");
        assertTrue(start > 0 && end > start);
        return layout.substring(start, end);
    }

    /** The attributes of the view with this id, up to the end of its start tag. */
    private static String view(final String layout, final String id)
    {
        final int at = layout.indexOf("android:id=\"@+id/" + id + "\"");
        assertTrue("missing: " + id, at >= 0);
        return layout.substring(layout.lastIndexOf('<', at), layout.indexOf('>', at));
    }

    @Test
    public void next_shows_with_two_senders_and_the_name_is_the_one_shown()
    {
        assertFalse(AirGroupVideoPanel.nextShown(0));
        assertFalse(AirGroupVideoPanel.nextShown(1));
        assertTrue(AirGroupVideoPanel.nextShown(2));
        assertTrue(AirGroupVideoPanel.nextShown(5));
        assertEquals("", AirGroupVideoPanel.senderName(0, "Amina"));
        assertEquals("", AirGroupVideoPanel.senderName(1, null));
        assertEquals("Amina", AirGroupVideoPanel.senderName(1, " Amina "));
        assertEquals("Yusuf", AirGroupVideoPanel.senderName(3, "Yusuf"));
    }

    /**
     * W6 (17.12.2026): on A the sender's tile read "Member #-1". The name was looked up for the key the panel shows,
     * which is "-1" while it shows nobody yet, and toxcore gives "-1" for a key it cannot read. Now a name comes only
     * from a member's key: the one shown, else the one who sent last; "-1" neither names nor counts.
     */
    @Test
    public void the_sender_is_named_by_a_member_key_never_by_minus_one() throws IOException
    {
        final String b = "0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF";
        final String c = "FEDCBA9876543210FEDCBA9876543210FEDCBA9876543210FEDCBA9876543210";
        final java.util.Map<String, Long> senders = new java.util.HashMap<>();
        assertNull(AirGroupVideoPanel.shownSenderKey("-1", senders));
        assertNull(AirGroupVideoPanel.shownSenderKey(null, null));
        senders.put("-1", 300L);
        assertNull(AirGroupVideoPanel.shownSenderKey("-1", senders));
        assertEquals(0, AirGroupVideoPanel.knownSenders(senders));
        senders.put(b, 100L);
        assertEquals(b, AirGroupVideoPanel.shownSenderKey("-1", senders));
        senders.put(c, 200L);
        assertEquals("the one who sent last", c, AirGroupVideoPanel.shownSenderKey("-1", senders));
        assertEquals("the one shown", b, AirGroupVideoPanel.shownSenderKey(b, senders));
        assertEquals(2, AirGroupVideoPanel.knownSenders(senders));
        assertFalse(AirGroupVideoPanel.isMemberKey("-1"));
        assertFalse(AirGroupVideoPanel.isMemberKey(b.substring(1)));
        assertFalse(AirGroupVideoPanel.isMemberKey(b.substring(1) + "G"));
        assertTrue(AirGroupVideoPanel.isMemberKey(b.toLowerCase(java.util.Locale.ROOT)));

        final String activity = read(JAVA + "GroupMessageListActivity.java");
        assertTrue(activity.contains("final String shown_key = AirGroupVideoPanel.shownSenderKey(\n"
                                     + "                                    ngc_video_showing_video_from_peer_pubkey, "
                                     + "lookup_ngc_incoming_video_peer_list);"));
        assertTrue(activity.contains("peer_name_txt = tox_group_peer_get_name__wrapper(group_id, shown_key);"));
        assertFalse(activity.contains("tox_group_peer_get_name__wrapper(group_id,\n"
                                      + "                                                                 "
                                      + "ngc_video_showing_video_from_peer_pubkey)"));
        assertTrue(activity.contains("show_ngc_senders(AirGroupVideoPanel.knownSenders(lookup_ngc_incoming_video_peer_list),"));
    }

    @Test
    public void the_panel_is_the_kit_group_call_and_keeps_its_ids() throws IOException
    {
        final String panel = panel();
        assertTrue(panel.contains("android:background=\"?attr/kqCallGround\""));
        for (final String id : new String[]{"ngc_audio_bar_in_v", "ngc_audio_bar_out_v", "ngc_video_view",
                                            "ngc_video_own_view", "ngc_camera_info_text", "ngc_camera_next_button",
                                            "ngc_video_off_button", "ngc_mute_button",
                                            "ngc_video_quality_toggle_button", "ngc_camera_toggle_button"})
        {
            assertTrue(id, panel.contains("android:id=\"@+id/" + id + "\""));
        }
        // The tiles: call-tile, corners 18, their faces and names; the levels thin, no "O" and "I" letters.
        assertTrue(read(RES + "drawable/air_bg_ngc_tile.xml").contains("?attr/kqCallTile"));
        assertTrue(read(RES + "drawable/air_bg_ngc_tile.xml").contains("@dimen/kq_radius_call_tile"));
        assertEquals(2, panel.split("android:background=\"@drawable/air_bg_ngc_tile\"", -1).length - 1);
        assertTrue(panel.contains("android:id=\"@+id/ngc_video_their_face\""));
        assertTrue(panel.contains("android:id=\"@+id/ngc_video_own_face\""));
        assertTrue(panel.contains("android:text=\"@string/air_you\""));
        assertFalse(panel.contains("android:text=\"O\""));
        assertFalse(panel.contains("android:text=\"I\""));
        assertFalse(panel.contains("md_always_black_1000"));
        assertFalse(panel.contains("circle_green"));
        assertFalse(panel.contains("textSize"));
        // The controls: the call's 60 circles with their words, Stop on the end's red.
        for (final String id : new String[]{"ngc_mute_button", "ngc_video_off_button", "ngc_camera_toggle_button",
                                            "ngc_stop_video_button"})
        {
            assertTrue(id, view(panel, id).contains("android:layout_width=\"@dimen/kq_size_call_button\""));
        }
        for (final String id : new String[]{"ngc_camera_next_button", "ngc_video_quality_toggle_button"})
        {
            assertTrue(id, view(panel, id).contains("android:layout_width=\"@dimen/kq_size_target_android\""));
        }
        assertTrue(panel.contains("android:background=\"@drawable/air_bg_call_decline\""));
        for (final String words : new String[]{"air_call_mic", "air_call_camera", "air_call_flip",
                                               "air_group_video_stop"})
        {
            assertTrue(words, panel.contains("android:text=\"@string/" + words + "\""));
        }
        // Each control's name to TalkBack; Stop names your group video, not leaving the group.
        final String[][] names = {{"ngc_mute_button", "air_call_mic"}, {"ngc_video_off_button", "air_call_camera"},
                                  {"ngc_camera_toggle_button", "air_call_flip_camera"},
                                  {"ngc_stop_video_button", "air_group_video_stop_name"},
                                  {"ngc_camera_next_button", "air_group_video_next"},
                                  {"ngc_video_quality_toggle_button", "air_group_video_quality"}};
        for (final String[] name : names)
        {
            assertTrue(name[0], view(panel, name[0]).contains(
                    "android:contentDescription=\"@string/" + name[1] + "\""));
        }
        final String strings = read(RES + "values/strings_air_calls.xml");
        assertTrue(strings.contains("<string name=\"air_group_video_stop_name\">Stop group video</string>"));
        assertFalse(panel.contains("air_call_end"));
    }

    @Test
    public void the_controls_do_what_they_did_with_the_kit_glyphs() throws IOException
    {
        final String activity = read(JAVA + "GroupMessageListActivity.java");
        final int start = activity.indexOf("AirGroupVideoPanel.styleTiles(");
        final int end = activity.indexOf("applyGroupVideoIcon();", start);
        assertTrue(start > 0 && end > start);
        final String setup = activity.substring(start, end);
        assertFalse(setup.contains("IconicsDrawable"));
        // Clicks, which TalkBack and a keyboard reach, no longer raw touches.
        assertFalse(setup.contains("setOnTouchListener"));
        assertTrue(setup.contains("ngc_camera_toggle_button.setOnClickListener(v -> ngc_flip_camera());"));
        assertTrue(setup.contains("ngc_camera_next_button.setOnClickListener(v -> ngc_next_sender());"));
        assertTrue(setup.contains("ngc_mute_button.setOnClickListener(v -> ngc_toggle_mic());"));
        assertTrue(setup.contains("ngc_video_off_button.setOnClickListener(v -> ngc_toggle_camera());"));
        assertTrue(setup.contains("ngc_video_quality_toggle_button.setOnClickListener(v -> ngc_toggle_quality());"));
        // Stop only stops: it never asks to start the group video.
        assertTrue(setup.replaceAll("\\s+", " ").contains(
                "ngc_stop_video_button.setOnClickListener(v -> { if (sending_video_to_group) {"
                + " toggle_group_video(v); } });"));
        // What they do is what the touch listeners did as the finger lifted.
        assertTrue(activity.contains("            closeCamera();\n\n            if (ngc_video_off == false)"));
        assertTrue(activity.contains(
                "ngc_video_showing_video_from_peer_pubkey = ngc_get_index_video_incoming_peer_list("));
        assertTrue(activity.contains("audio_thread = new AudioRecording();"));
        assertTrue(activity.contains("PREF__ngc_video_max_quantizer = HIGHER_NGC_VIDEO_QUANTIZER;"));
        // The sender's name instead of "streams:N".
        assertFalse(activity.contains("\"streams:0\""));
        assertFalse(activity.contains("\"streams:\" +"));
        // The members with a key count (W6: "-1" is no member).
        assertTrue(activity.contains("show_ngc_senders(AirGroupVideoPanel.knownSenders(lookup_ngc_incoming_video_peer_list),\n"
                                     + "                                             peer_name_txt);"));
        assertFalse(read(JAVA + "HelperGroup.java").contains("ngc_set_video_info_text"));
        final String look = read(JAVA + "AirGroupVideoPanel.java");
        assertTrue(look.contains(
                "button.setImageResource(muted ? R.drawable.air_call_ic_mic_off : R.drawable.kq_ic_mic);"));
        assertTrue(look.contains(
                "button.setImageResource(on ? R.drawable.kq_ic_video : R.drawable.air_call_ic_video_off);"));
        // The switches' states to TalkBack, with the call screen's words for the microphone and the camera.
        assertTrue(look.contains("say(button, muted ? R.string.air_call_mic_off : R.string.air_call_mic_on);"));
        assertTrue(look.contains("say(button, on ? R.string.air_call_camera_on : R.string.air_call_camera_off);"));
        assertTrue(look.contains(
                "say(button, high ? R.string.air_group_video_quality_high : R.string.air_group_video_quality_low);"));
        assertTrue(look.contains("ViewCompat.setStateDescription(button, button.getContext().getString(state));"));
    }
}
