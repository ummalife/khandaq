package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C06; the old conferences' info and member pages have no mockup of their own): they take the
 * nearest components of the kit's pages: each part under its heading (KQ.Heading in the ink), an id or a key on a card
 * in the mono type left to right, the title in the base field with its label, the member's photo the hero of 96; no
 * literal size of type, no dummy words, every id the screens fill in kept.
 */
public class ConferencePagesKitTest
{
    private static String layout(final String name) throws IOException
    {
        return new String(Files.readAllBytes(Paths.get("src/main/res/layout/" + name)), StandardCharsets.UTF_8);
    }

    @Test
    public void the_info_page_takes_the_kits_parts() throws IOException
    {
        final String info = layout("activity_conferenceinfo.xml");
        for (final String id : new String[]{"@+id/toolbar", "@+id/conf_id_text", "@+id/conf_name_text",
                                            "@+id/conf_num_msgs_text", "@+id/conf_num_system_msgs_text"})
        {
            assertTrue(id, info.contains("android:id=\"" + id + "\""));
        }
        assertTrue(info.contains("@style/TextAppearance.KQ.Heading"));
        assertTrue(info.contains("@style/TextAppearance.KQ.Mono"));
        assertTrue(info.contains("android:background=\"@drawable/air_bg_input\""));
        assertTrue(info.contains("android:labelFor=\"@+id/conf_name_text\""));
        assertFalse(info.contains("android:textSize="));
        assertFalse(info.contains("DUMMY"));
        assertFalse(info.contains("TextInputLayout"));
    }

    @Test
    public void the_member_page_takes_the_kits_parts() throws IOException
    {
        final String peer = layout("activity_conference_peer_info.xml");
        for (final String id : new String[]{"@+id/toolbar", "@+id/pi_profile_icon", "@+id/pi_nick_text",
                                            "@+id/pi_toxprvkey_textview"})
        {
            assertTrue(id, peer.contains("android:id=\"" + id + "\""));
        }
        assertTrue(peer.contains("android:layout_width=\"@dimen/kq_size_avatar_large\""));
        assertTrue(peer.contains("@style/TextAppearance.KQ.Mono"));
        assertFalse(peer.contains("android:textSize="));
        assertFalse(peer.contains("DUMMY"));
        assertFalse(peer.contains("civ_border_color"));
    }
}
