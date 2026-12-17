package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Set;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C05 video): the video viewer's controls are the kit's play bar (.mm-playbar), a layout of our
 * own under the picture: Play or Pause, "position / length" in tabular figures read left to right, the bar under them,
 * white over the media control. Media3 still finds every view the viewer's code uses by its id: the bar it steps 5 s
 * (exo_progress), the plate the caption stands above (exo_bottom_bar), Play and Pause, the two times.
 */
public class VideoControllerKitTest
{
    private static final String RES = "src/main/res/";
    private static final String ANDROID = "http://schemas.android.com/apk/res/android";
    private static final String APP = "http://schemas.android.com/apk/res-auto";

    private static Document xml(final String path) throws Exception
    {
        final DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        return factory.newDocumentBuilder().parse(new File(RES + path));
    }

    private static String read(final String path) throws IOException
    {
        return new String(Files.readAllBytes(new File(RES + path).toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void the_viewer_takes_the_kits_play_bar() throws Exception
    {
        final Document viewer = xml("layout/activity_media_viewer.xml");
        final NodeList players = viewer.getElementsByTagName("androidx.media3.ui.PlayerView");
        assertEquals(1, players.getLength());
        final Element player = (Element) players.item(0);
        assertEquals("@layout/kq_video_controller", player.getAttributeNS(APP, "controller_layout_id"));
        assertEquals("@drawable/kq_ic_play_filled", player.getAttributeNS(APP, "play_icon"));
        assertEquals("@drawable/kq_ic_pause_filled", player.getAttributeNS(APP, "pause_icon"));
        assertEquals("true", player.getAttributeNS(APP, "use_controller"));
        assertEquals("shown and hidden at once", "false", player.getAttributeNS(APP, "animation_enabled"));
    }

    @Test
    public void every_view_media3_and_the_viewer_look_up_is_there() throws Exception
    {
        final Document controls = xml("layout/kq_video_controller.xml");
        final Set<String> ids = new HashSet<>();
        final NodeList all = controls.getElementsByTagName("*");
        for (int i = 0; i < all.getLength(); i++)
        {
            final String id = ((Element) all.item(i)).getAttributeNS(ANDROID, "id");
            if (!id.isEmpty())
            {
                assertTrue("Media3's own ids, not new ones: " + id, id.startsWith("@id/exo_"));
                ids.add(id);
            }
        }
        for (final String id : new String[]{"@id/exo_bottom_bar", "@id/exo_play_pause", "@id/exo_time",
                                            "@id/exo_position", "@id/exo_duration", "@id/exo_progress"})
        {
            assertTrue(id, ids.contains(id));
        }
        final Element bar = (Element) controls.getElementsByTagName("androidx.media3.ui.DefaultTimeBar").item(0);
        assertEquals("@id/exo_progress", bar.getAttributeNS(ANDROID, "id"));
        assertEquals("ltr", bar.getAttributeNS(ANDROID, "layoutDirection"));
        assertEquals("@dimen/kq_size_target_android", bar.getAttributeNS(APP, "touch_target_height"));
        assertEquals("?attr/kqFixedWhite", bar.getAttributeNS(APP, "played_color"));
        assertEquals("?attr/kqMediaControl", bar.getAttributeNS(APP, "unplayed_color"));
    }

    @Test
    public void the_time_reads_left_to_right_in_tabular_figures_and_the_slash_is_not_read() throws Exception
    {
        final String layout = read("layout/kq_video_controller.xml");
        assertFalse("no literal colour", layout.matches("(?s).*\"#[0-9A-Fa-f]{6,8}\".*"));
        final Document controls = xml("layout/kq_video_controller.xml");
        final NodeList texts = controls.getElementsByTagName("TextView");
        assertEquals(3, texts.getLength());
        for (int i = 0; i < texts.getLength(); i++)
        {
            final Element text = (Element) texts.item(i);
            if (text.getAttributeNS(ANDROID, "id").isEmpty())
            {
                assertEquals("@string/kq_video_time_separator", text.getAttributeNS(ANDROID, "text"));
                assertEquals("no", text.getAttributeNS(ANDROID, "importantForAccessibility"));
            }
            else
            {
                assertEquals("tnum", text.getAttributeNS(ANDROID, "fontFeatureSettings"));
            }
        }
        final Element time = (Element) ((Element) texts.item(0)).getParentNode();
        assertEquals("@id/exo_time", time.getAttributeNS(ANDROID, "id"));
        assertEquals("ltr", time.getAttributeNS(ANDROID, "layoutDirection"));
        assertTrue(read("values/strings_video_controller.xml")
                           .contains("<string name=\"kq_video_time_separator\" translatable=\"false\">/</string>"));
    }
}
