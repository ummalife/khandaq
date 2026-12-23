package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (inbox #92): how the photo viewer and the video viewer take the swipe that closes them. The media sit in a
 * MediaSwipeDismissLayout, which moves them; the top bar and the bottom bar (redesign v2) stay out of it, above it,
 * and fade; the root keeps the
 * black, which lies under the system bars too and fades; the windows are see-through, so the chat shows behind; and
 * each viewer attaches the layout with its photo and its player. Views cannot be built from the app's resources in a
 * JVM test here, so this reads the resources and the sources, as the other audit tests do.
 */
public class MediaSwipeDismissWiringTest
{
    private static final String MAIN = "src/main/";
    private static final String SWIPE = "com.zoffcc.applications.trifa.MediaSwipeDismissLayout";

    @Test
    public void the_photo_viewer_moves_its_photo_and_not_its_bar()
    {
        final Document layout = xml("res/layout/activity_imageviewer.xml");
        final Element swipe = mediaUnderABar(layout);
        assertEquals(Arrays.asList("@+id/big_image"), childIds(swipe));
    }

    @Test
    public void the_video_viewer_moves_its_photo_its_player_and_its_spinner_and_not_its_bar()
    {
        final Document layout = xml("res/layout/activity_media_viewer.xml");
        final Element swipe = mediaUnderABar(layout);
        assertEquals(Arrays.asList("@+id/media_photo_view", "@+id/media_player_view", "@+id/media_loading"),
                     childIds(swipe));
    }

    @Test
    public void both_viewers_are_see_through_windows()
    {
        final Document manifest = xml("AndroidManifest.xml");
        final Element photo = activity(manifest, "com.zoffcc.applications.trifa.ImageviewerActivity_SD");
        final Element video = activity(manifest, "com.zoffcc.applications.trifa.MediaViewerActivity");
        // Each keeps the theme it had (the photo viewer the app's), only see-through.
        assertEquals("@style/AppTheme.Viewer", photo.getAttribute("android:theme"));
        assertEquals("@style/KhandaqMediaTheme.Viewer", video.getAttribute("android:theme"));
        // A see-through activity may not ask for an orientation: Android 8.0 throws.
        assertFalse(photo.hasAttribute("android:screenOrientation"));
        assertFalse(video.hasAttribute("android:screenOrientation"));

        final Document styles = xml("res/values/styles.xml");
        for (final String name : new String[]{"AppTheme.Viewer", "KhandaqMediaTheme.Viewer"})
        {
            final Element style = style(styles, name);
            assertEquals("true", item(style, "android:windowIsTranslucent"));
            assertEquals("@android:color/transparent", item(style, "android:windowBackground"));
        }
        // The parent comes from the name; the photo viewer's is the app's theme with the platform's navigation bar.
        assertFalse(style(styles, "KhandaqMediaTheme.Viewer").hasAttribute("parent"));
        assertEquals("AppTheme.PlatformNavigationBar", style(styles, "AppTheme.Viewer").getAttribute("parent"));
        assertFalse(style(styles, "AppTheme.PlatformNavigationBar").hasAttribute("parent"));
        assertNotNull("the photo viewer's own theme is still there", style(styles, "AppTheme"));
        assertNotNull(style(styles, "KhandaqMediaTheme"));
    }

    @Test
    public void both_viewers_attach_the_layout_with_their_photo_and_player()
    {
        final String photo = squeeze(source("ImageviewerActivity_SD.java"));
        assertTrue(photo.contains("MediaSwipeDismissLayout.attach(this, findViewById(R.id.media_swipe_dismiss), "
                                  + "findViewById(R.id.media_overlay_bar), findViewById(R.id.big_image), null);"));
        assertTrue("attached once the layout is set",
                   photo.indexOf("setContentView(R.layout.activity_imageviewer);")
                   < photo.indexOf("MediaSwipeDismissLayout.attach("));
        final String video = squeeze(source("MediaViewerActivity.java"));
        assertTrue(video.contains("photoView = findViewById(R.id.media_photo_view); "
                                  + "playerView = findViewById(R.id.media_player_view);"));
        assertTrue(video.contains("MediaSwipeDismissLayout.attach(this, findViewById(R.id.media_swipe_dismiss), "
                                  + "findViewById(R.id.media_overlay_bar), photoView, playerView);"));
        assertTrue("attached after the views are found",
                   video.indexOf("playerView = findViewById") < video.indexOf("MediaSwipeDismissLayout.attach("));
    }

    @Test
    public void the_seek_bar_is_the_one_of_the_player_controls()
    {
        // The controls of media3 1.4 name their seek bar exo_progress; a drag does not start on it, nor near it.
        final String layout = squeeze(source("MediaSwipeDismissLayout.java"));
        assertTrue(layout.contains("!isOver(layout, player.findViewById(androidx.media3.ui.R.id.exo_progress), x, y, "
                                   + "layout.touchSlop);"));
        assertTrue(layout.contains("player.hideController();"));
    }

    @Test
    public void both_viewers_have_a_bottom_bar_with_share_the_page_and_save_that_fades_with_the_top_bar()
    {
        for (final String name : new String[]{"activity_imageviewer.xml", "activity_media_viewer.xml"})
        {
            final Element bar = children(xml("res/layout/" + name).getDocumentElement()).get(2);
            assertEquals(name, "?attr/kqMediaShade", bar.getAttribute("android:background"));
            assertFalse(name, bar.hasAttribute("android:visibility"));
            final List<Element> kids = children(bar);
            // KHANDAQ (accessibility A-12): Previous and Next beside the page (MediaViewerTurnsTest).
            assertEquals(name, Arrays.asList("@+id/media_viewer_share", "@+id/media_viewer_previous",
                                             "@+id/media_viewer_where", "@+id/media_viewer_next",
                                             "@+id/media_viewer_save"), childIds(bar));
            assertEquals(name, "@drawable/kq_ic_share", kids.get(0).getAttribute("android:src"));
            assertEquals(name, "@string/air_file_share", kids.get(0).getAttribute("android:contentDescription"));
            assertEquals(name, "@drawable/kq_ic_download", kids.get(4).getAttribute("android:src"));
            assertEquals(name, "@string/air_file_save", kids.get(4).getAttribute("android:contentDescription"));
            // Save waits for its viewer to say it may save; invisible keeps the page in the middle.
            assertEquals(name, "invisible", kids.get(4).getAttribute("android:visibility"));
            for (final Element button : new Element[]{kids.get(0), kids.get(4)})
            {
                assertEquals(name, "@dimen/kq_size_target_android", button.getAttribute("android:layout_width"));
                assertEquals(name, "@dimen/kq_size_target_android", button.getAttribute("android:layout_height"));
                assertEquals(name, "?attr/kqFixedWhite", button.getAttribute("app:tint"));
            }
        }
        // Each viewer binds it with the source and the save of More, and Save shows where the viewer may save.
        for (final String name : new String[]{"ImageviewerActivity_SD.java", "MediaViewerActivity.java"})
        {
            final String code = squeeze(source(name));
            assertTrue(name, code.contains("ChatFileShare.bindMoreButton(this, shared, "));
            assertTrue(name, code.contains("ChatFileShare.bindBottomBar(this, shared, "));
            assertTrue(name, code.contains("MediaAlbumViewer.maySave(this), () -> MediaAlbumViewer.saveOf(this));"));
            assertTrue(name, code.indexOf("MediaAlbumViewer.attach(") < code.indexOf("MediaAlbumViewer.maySave("));
        }
        final String share = squeeze(source("ChatFileShare.java"));
        assertTrue(share.contains("share.setOnClickListener(v -> onMoreItem(activity, MENU_SHARE, source, progress, "
                                  + "null));"));
        assertTrue(share.contains("saving.setVisibility(saveShown ? View.VISIBLE : View.INVISIBLE);"));
        assertTrue(share.contains("onMoreItem(activity, MENU_SAVE, source, progress, run);"));
        // The page of an album in the middle of the bar, no more after the date.
        final String album = squeeze(source("MediaAlbumViewer.java"));
        assertTrue(album.contains("final TextView where = activity.findViewById(R.id.media_viewer_where);"));
        assertFalse(album.contains("R.id.media_overlay_date"));
        // The bar fades with the top bar, and the player ends where it begins.
        final String swipe = squeeze(source("MediaSwipeDismissLayout.java"));
        assertTrue(swipe.contains("final View bottom = activity.findViewById(R.id.media_viewer_bottom_bar);"));
        assertTrue(swipe.contains("bottom.setAlpha(backdropAlpha);"));
        final String video = squeeze(source("MediaViewerActivity.java"));
        assertTrue(video.contains("playerView.post(() -> playerView.setPadding(0, 0, 0, height));"));
    }

    // ---- helpers ----

    /**
     * The layout's root keeps the black, holds a MediaSwipeDismissLayout filling it first, and the top bar and the
     * bottom bar after it, above; returns the swipe layout.
     */
    private static Element mediaUnderABar(final Document layout)
    {
        final Element root = layout.getDocumentElement();
        assertEquals("@android:color/black", root.getAttribute("android:background"));
        final List<Element> children = children(root);
        assertEquals(3, children.size());
        final Element swipe = children.get(0);
        assertEquals(SWIPE, swipe.getTagName());
        assertEquals("@+id/media_swipe_dismiss", swipe.getAttribute("android:id"));
        assertEquals("match_parent", swipe.getAttribute("android:layout_width"));
        assertEquals("match_parent", swipe.getAttribute("android:layout_height"));
        assertFalse("the black is the root's, under the system bars", swipe.hasAttribute("android:background"));
        final Element bar = children.get(1);
        assertEquals("@+id/media_overlay_bar", bar.getAttribute("android:id"));
        assertSame(root, bar.getParentNode());
        assertEquals("@+id/media_viewer_bottom_bar", children.get(2).getAttribute("android:id"));
        return swipe;
    }

    private static List<String> childIds(final Element parent)
    {
        final List<String> ids = new ArrayList<>();
        for (final Element child : children(parent))
        {
            ids.add(child.getAttribute("android:id"));
        }
        return ids;
    }

    private static List<Element> children(final Element parent)
    {
        final List<Element> elements = new ArrayList<>();
        final NodeList nodes = parent.getChildNodes();
        for (int i = 0; i < nodes.getLength(); i++)
        {
            if (nodes.item(i).getNodeType() == Node.ELEMENT_NODE)
            {
                elements.add((Element) nodes.item(i));
            }
        }
        return elements;
    }

    private static Element activity(final Document manifest, final String name)
    {
        final NodeList activities = manifest.getElementsByTagName("activity");
        for (int i = 0; i < activities.getLength(); i++)
        {
            final Element activity = (Element) activities.item(i);
            if (name.equals(activity.getAttribute("android:name")))
            {
                return activity;
            }
        }
        fail("no activity " + name);
        return null;
    }

    private static Element style(final Document styles, final String name)
    {
        final NodeList all = styles.getElementsByTagName("style");
        for (int i = 0; i < all.getLength(); i++)
        {
            final Element style = (Element) all.item(i);
            if (name.equals(style.getAttribute("name")))
            {
                return style;
            }
        }
        fail("no style " + name);
        return null;
    }

    private static String item(final Element style, final String name)
    {
        for (final Element item : children(style))
        {
            if (name.equals(item.getAttribute("name")))
            {
                return item.getTextContent().trim();
            }
        }
        fail("no " + name + " in " + style.getAttribute("name"));
        return null;
    }

    private static Document xml(final String path)
    {
        try
        {
            final DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            return factory.newDocumentBuilder().parse(new File(MAIN + path));
        }
        catch (Exception e)
        {
            throw new AssertionError("cannot read " + path, e);
        }
    }

    private static String source(final String name)
    {
        try
        {
            return new String(Files.readAllBytes(new File(MAIN + "java/com/zoffcc/applications/trifa/" + name).toPath()),
                              StandardCharsets.UTF_8);
        }
        catch (IOException e)
        {
            throw new AssertionError("cannot read " + name, e);
        }
    }

    /** The source with every run of white space as one space. */
    private static String squeeze(final String source)
    {
        return source.replaceAll("\\s+", " ");
    }
}
