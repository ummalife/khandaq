package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (21.12.2026): the navigation bar of a screen that paints no bar of its own comes from the theme. It was the
 * platform's, a black band under the light pages of sharing, the search over all chats, network diagnostics, an old
 * conference and others. What the theme then gives a window on a version of Android is tested with the app's resources
 * (org.khandaq.messenger.oldandroid.NavigationBarsTest, Gradle's testOldAndroid); here the files.
 */
public class NavigationBarThemeTest
{
    private static final String MAIN = "src/main/";
    private static final String COLOUR = "android:navigationBarColor";
    private static final String DARK_BUTTONS = "android:windowLightNavigationBar";

    @Test
    public void the_bar_is_on_the_surface_with_buttons_that_can_be_seen_on_it() throws Exception
    {
        final Map<String, String> light = new LinkedHashMap<>();
        light.put(COLOUR, "?attr/kqSurface");
        light.put(DARK_BUTTONS, "true");
        assertEquals("the light theme", light, items("values-v27", "Base.AppTheme"));
        assertEquals("the dark theme, light buttons are the platform's", Collections.singletonMap(COLOUR, "?attr/kqSurface"),
                     items("values-night", "Base.AppTheme"));
        // The theme of Android 8.0 has no word for dark buttons: on a light bar its light ones could not be seen.
        assertEquals("Android 8.0, the light theme", Collections.emptyMap(), items("values", "Base.AppTheme"));
        for (final String values : new String[]{"values", "values-night"})
        {
            final Element app = style(values, "AppTheme");
            assertEquals(values, "Base.AppTheme", app.getAttribute("parent"));
            assertTrue(values, Collections.disjoint(items(values, "AppTheme").keySet(),
                                                    Arrays.asList(COLOUR, DARK_BUTTONS)));
        }
    }

    @Test
    public void the_launch_screen_a_call_and_the_photo_viewer_keep_the_platforms_bar() throws Exception
    {
        final Map<String, String> platform = new LinkedHashMap<>();
        platform.put(COLOUR, "@null");
        platform.put(DARK_BUTTONS, "false");
        assertEquals(platform, items("values", "AppTheme.PlatformNavigationBar"));
        final Set<String> keep = new TreeSet<>();
        for (final String values : new String[]{"values", "values-night"})
        {
            final NodeList styles = parsed("res/" + values + "/styles.xml").getElementsByTagName("style");
            for (int i = 0; i < styles.getLength(); i++)
            {
                final Element style = (Element) styles.item(i);
                if (style.getAttribute("parent").equals("AppTheme.PlatformNavigationBar"))
                {
                    keep.add(values + " " + style.getAttribute("name"));
                }
            }
        }
        assertEquals(new TreeSet<>(Arrays.asList("values AppTheme.Viewer", "values FullscreenTheme", "values SplashTheme",
                                                 "values-night FullscreenTheme")), keep);
    }

    /** uCrop's screens have a theme of their own, dark in both modes: the bar goes on with the row of the tools. */
    @Test
    public void the_crop_has_its_bar_in_the_colour_of_its_tools() throws Exception
    {
        assertEquals("@color/ucrop_color_widget_background", items("values", "KhandaqCropTheme").get(COLOUR));
        final Set<String> crops = new HashSet<>();
        final NodeList activities = parsed("AndroidManifest.xml").getElementsByTagName("activity");
        for (int i = 0; i < activities.getLength(); i++)
        {
            final Element activity = (Element) activities.item(i);
            if (activity.getAttribute("android:theme").equals("@style/KhandaqCropTheme"))
            {
                crops.add(activity.getAttribute("android:name"));
            }
        }
        assertEquals(new HashSet<>(Arrays.asList("com.zoffcc.applications.trifa.PhotoCropActivity",
                                                 "com.zoffcc.applications.trifa.AvatarCropActivity")), crops);
    }

    private static Document parsed(final String path) throws Exception
    {
        return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new File(MAIN + path));
    }

    private static Element style(final String values, final String name) throws Exception
    {
        final NodeList styles = parsed("res/" + values + "/styles.xml").getElementsByTagName("style");
        for (int i = 0; i < styles.getLength(); i++)
        {
            if (name.equals(((Element) styles.item(i)).getAttribute("name")))
            {
                return (Element) styles.item(i);
            }
        }
        throw new AssertionError(values + " has no style " + name);
    }

    private static Map<String, String> items(final String values, final String name) throws Exception
    {
        final Map<String, String> items = new LinkedHashMap<>();
        final NodeList all = style(values, name).getElementsByTagName("item");
        for (int i = 0; i < all.getLength(); i++)
        {
            items.put(((Element) all.item(i)).getAttribute("name"), all.item(i).getTextContent().trim());
        }
        return items;
    }
}
