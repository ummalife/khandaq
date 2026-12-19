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

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C02, C11): the kit's Android top bar (.android .toolbar) on the header over Settings and My
 * profile and on every page's bar (AirScreenKit.kitBar), and the strips under the system bars of the main screen edge
 * to edge (AirBarStrips), where the window paints no bar any more (Android 16 for an app that targets it).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "w360dp-h780dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class AirKitBarTest
{
    private static final int STATUS = 0xFFFFFFFF;
    private static final int TABS = 0xFFF1F5F4;

    /** A dimension of air_dimens.xml, in dp. */
    private static float dp(final String name)
    {
        final String dimens = ChatPinsTest.read("src/main/res/values/air_dimens.xml");
        final Matcher found = Pattern.compile("<dimen name=\"" + name + "\">([0-9.]+)dp</dimen>").matcher(dimens);
        assertTrue(name, found.find());
        return Float.parseFloat(found.group(1));
    }

    @Test
    public void the_title_and_the_actions_stand_where_the_kit_puts_them()
    {
        // The kit: 6 of padding at each side of the bar, a target of 48 for the way back, the title 12 after the
        // padding without it (.bartext:first-child) and 5 after the way back (.bartext).
        assertEquals(6f + 12f, dp("air_bar_title_start"), 0f);
        assertEquals(6f + 48f + 5f, dp("air_bar_title_after_back"), 0f);
        // The platform's button of the way back is 56 wide, 8 wider than the kit's target: 2 of padding put its glyph
        // where the kit's stands, 6 + 24 from the edge.
        assertEquals(6f + 24f - 56f / 2f, dp("air_bar_padding_start"), 0f);

        final String kit = ChatPinsTest.read("src/main/java/com/zoffcc/applications/trifa/AirScreenKit.java");
        final String bar = kit.substring(kit.indexOf("static void kitBar("), kit.indexOf("static ImageView rowChevron("));
        assertTrue(bar.contains("toolbar.setPaddingRelative(res.getDimensionPixelSize(R.dimen.air_bar_padding_start), "
                                + "toolbar.getPaddingTop(),\n"
                                + "                                   res.getDimensionPixelSize(R.dimen.kq_space_6), "
                                + "toolbar.getPaddingBottom());"));
        assertTrue(bar.contains("toolbar.setContentInsetsRelative(res.getDimensionPixelSize(R.dimen.air_bar_title_start), "
                                + "0);"));
        assertTrue(bar.contains("toolbar.setContentInsetStartWithNavigation(res.getDimensionPixelSize("
                                + "R.dimen.air_bar_title_after_back));"));
    }

    @Test
    public void both_bars_take_the_kits_bar()
    {
        final String frame = ChatPinsTest.read("src/main/java/com/zoffcc/applications/trifa/AirScreenActivity.java");
        assertTrue(frame.contains("AirScreenKit.kitBar(toolbar, bar);"));
        final String main = ChatPinsTest.read("src/main/java/com/zoffcc/applications/trifa/MainActivity.java");
        assertTrue(main.contains("AirScreenKit.kitBar(toolbar, getSupportActionBar());"));
        final String kit = ChatPinsTest.read("src/main/java/com/zoffcc/applications/trifa/AirScreenKit.java");
        final String bar = kit.substring(kit.indexOf("static void kitBar("), kit.indexOf("static ImageView rowChevron("));
        assertTrue(bar.contains("AppCompatResources.getDrawable(context, R.drawable.kq_ic_arrow_left)"));
        assertTrue(bar.contains("bar.setHomeAsUpIndicator(back);"));
    }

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
        // The root of the screen, or AppCompat's frame around it, whichever takes the bars as its padding.
        assertTrue(paint.contains("for (final int id : new int[]{R.id.main_root, androidx.appcompat.R.id.action_bar_root})"));
        assertTrue(paint.contains("fits.setBackground(new AirBarStrips(fits, statusBar, navigationBar));"));
        final String layout = ChatPinsTest.read("src/main/res/layout/activity_main.xml");
        final int root = layout.indexOf("<RelativeLayout");
        final String rootTag = layout.substring(root, layout.indexOf(">", root));
        assertTrue(rootTag.contains("android:id=\"@+id/main_root\""));
        assertTrue(rootTag.contains("android:fitsSystemWindows=\"true\""));
    }
}
