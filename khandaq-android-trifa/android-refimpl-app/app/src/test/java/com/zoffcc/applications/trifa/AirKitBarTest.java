package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.view.View;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C02, C11): the strips under the system bars of the main screen edge to edge (AirBarStrips),
 * where the window paints no bar any more (Android 16 for an app that targets it).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "w360dp-h780dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class AirKitBarTest
{
    private static final int STATUS = 0xFFFFFFFF;
    private static final int TABS = 0xFFF1F5F4;

    /** The strips of a root 100 by 400, drawn into a picture of that size. */
    private static Bitmap drawn(final AirBarStrips strips)
    {
        final Bitmap picture = Bitmap.createBitmap(100, 400, Bitmap.Config.ARGB_8888);
        strips.setBounds(0, 0, 100, 400);
        strips.draw(new Canvas(picture));
        return picture;
    }

    @Test
    public void edge_to_edge_the_root_paints_the_status_bar_as_the_bar_under_it_and_the_rest_as_the_page()
    {
        final Activity screen = Robolectric.buildActivity(Activity.class).setup().get();
        final View root = new View(screen);
        // Edge to edge the root takes the status bar's height as its padding on top, the navigation bar's below.
        root.setPadding(0, 40, 0, 30);
        final AirBarStrips strips = new AirBarStrips(root, STATUS, TABS);
        Bitmap picture = drawn(strips);
        assertEquals(STATUS, picture.getPixel(50, 0));
        assertEquals(STATUS, picture.getPixel(50, 39));
        assertEquals(TABS, picture.getPixel(50, 40));
        assertEquals(TABS, picture.getPixel(50, 399));
        assertEquals(STATUS, strips.statusBar());
        assertEquals(TABS, strips.navigationBar());

        // The tabs gone (a section of Settings, My profile): the navigation bar's strip as the page's bar.
        strips.setColours(STATUS, STATUS);
        picture = drawn(strips);
        assertEquals(STATUS, picture.getPixel(50, 399));

        // Before edge to edge the window keeps the bars out of the root: no padding, nothing of the status bar's.
        root.setPadding(0, 0, 0, 0);
        strips.setColours(STATUS, TABS);
        picture = drawn(strips);
        assertEquals(TABS, picture.getPixel(50, 0));
    }

    @Test
    public void the_main_screen_paints_its_bars_through_the_strips()
    {
        final String main = ChatPinsTest.read("src/main/java/com/zoffcc/applications/trifa/MainActivity.java");
        final String paint = main.substring(main.indexOf("private void paintSystemBars("));
        assertTrue(paint.contains("window.setStatusBarColor(statusBar);"));
        assertTrue(paint.contains("window.setNavigationBarColor(navigationBar);"));
        assertTrue(paint.contains("final View root = findViewById(R.id.main_root);"));
        assertTrue(paint.contains("root.setBackground(new AirBarStrips(root, statusBar, navigationBar));"));
        final String layout = ChatPinsTest.read("src/main/res/layout/activity_main.xml");
        final int root = layout.indexOf("<RelativeLayout");
        final String rootTag = layout.substring(root, layout.indexOf(">", root));
        assertTrue(rootTag.contains("android:id=\"@+id/main_root\""));
        assertTrue(rootTag.contains("android:fitsSystemWindows=\"true\""));
    }
}
