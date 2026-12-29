package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.pm.ApplicationInfo;
import android.content.res.Resources;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageButton;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 15): the dot of a version on offer sits on the Settings button in the header of the main screen, at
 * the top end corner of its icon and mirrored right to left, and is said after the button's name; the bottom
 * navigation it was first put on is never shown.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class UpdateDotTest
{
    private static final int SIDE = 126;
    /** The sizes of kq_size_dot and kq_size_icon at 420 dpi; the JVM tests have no resources of the app. */
    private static final int DOT = 21;
    private static final int ICON = 53;
    private static final int INK = 0xff1c1b1f;

    private static void mark(final View settings, final CharSequence offer)
    {
        UpdateFlow.markSettings(settings, "Settings", offer, INK, DOT, ICON);
    }

    private static ImageButton button(final int direction)
    {
        final Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        // As the app's manifest says (android:supportsRtl); without it a view never resolves right to left.
        activity.getApplicationInfo().flags |= ApplicationInfo.FLAG_SUPPORTS_RTL;
        final FrameLayout root = new FrameLayout(activity);
        root.setLayoutDirection(direction);
        final ImageButton settings = new ImageButton(worded(activity));
        root.addView(settings, new FrameLayout.LayoutParams(SIDE, SIDE));
        activity.setContentView(root);
        // A measure resolves the direction, as the first frame does.
        final int exactly = View.MeasureSpec.makeMeasureSpec(SIDE * 4, View.MeasureSpec.EXACTLY);
        root.measure(exactly, exactly);
        settings.layout(0, 0, SIDE, SIDE);
        return settings;
    }

    /**
     * The activity with the app's words in English, which the JVM tests do not have otherwise: the offer is said after
     * the name with the full stop of the language (docs/SPOKEN.md).
     */
    private static Context worded(final Activity activity)
    {
        final Resources words = AirNamesIsolatedTest.language("values").getResources();
        return new ContextWrapper(activity)
        {
            @Override
            public Resources getResources()
            {
                return words;
            }
        };
    }

    private static Rect dotOf(final View settings)
    {
        final Object dot = settings.getTag(R.id.air_update_dot);
        assertTrue("a dot", dot instanceof Drawable);
        return ((Drawable) dot).getBounds();
    }

    @Test
    public void marksTheButtonAtTheEndOfItsIconAndTakesTheMarkAway()
    {
        final ImageButton settings = button(View.LAYOUT_DIRECTION_LTR);
        mark(settings, "Version 0.3.0 is available");
        final Rect dot = dotOf(settings);
        assertEquals(DOT, dot.width());
        assertEquals(DOT, dot.height());
        assertTrue("at the end of the icon: " + dot, dot.centerX() > SIDE / 2);
        assertTrue("above its middle: " + dot, dot.centerY() < SIDE / 2);
        assertEquals("Settings. Version 0.3.0 is available", settings.getContentDescription().toString());

        final Object first = settings.getTag(R.id.air_update_dot);
        mark(settings, "Version 0.3.1 is available");
        assertNotSame("one dot, put again", first, settings.getTag(R.id.air_update_dot));
        assertEquals("Settings. Version 0.3.1 is available", settings.getContentDescription().toString());

        mark(settings, null);
        assertNull(settings.getTag(R.id.air_update_dot));
        assertEquals("Settings", settings.getContentDescription().toString());
    }

    @Test
    public void mirrorsTheDotRightToLeft()
    {
        final ImageButton settings = button(View.LAYOUT_DIRECTION_RTL);
        mark(settings, "Version 0.3.0 is available");
        final Rect dot = dotOf(settings);
        assertTrue("at the start of the box, the end of the icon in Arabic: " + dot, dot.centerX() < SIDE / 2);
        assertTrue("above its middle: " + dot, dot.centerY() < SIDE / 2);
    }

    @Test
    public void followsANewLayout()
    {
        final ImageButton settings = button(View.LAYOUT_DIRECTION_LTR);
        mark(settings, "Version 0.3.0 is available");
        final Rect before = new Rect(dotOf(settings));
        settings.layout(0, 0, SIDE * 2, SIDE * 2);
        assertFalse("placed again: " + before, before.equals(dotOf(settings)));
    }

    @Test
    public void isPutOnTheSettingsTabOfTheMainScreen() throws IOException
    {
        final String flow = new String(Files.readAllBytes(Paths.get(
                "src/main/java/com/zoffcc/applications/trifa/UpdateFlow.java")), StandardCharsets.UTF_8);
        assertTrue(flow.contains("final AirTabBar tabs = main.findViewById(R.id.air_tab_bar);"));
        assertTrue(flow.contains("tabs.markOffer(AirTabs.Tab.SETTINGS, offer ?"));
        assertFalse("the bottom navigation is never shown", flow.contains("bottom_nav"));
        // On the icon of the tab, the offer said by the tab, kept over a new set of tabs.
        final String bar = new String(Files.readAllBytes(Paths.get(
                "src/main/java/com/zoffcc/applications/trifa/AirTabBar.java")), StandardCharsets.UTF_8)
                .replace("\r\n", "\n");
        assertTrue(bar.contains("UpdateFlow.markSettings(pill, label.getText(), offer, AirUi.color(getContext(), "
                                + "R.color.kq_ink),"));
        assertTrue(bar.contains("res.getDimensionPixelSize(R.dimen.air_tabs_icon));"));
        assertTrue(bar.contains("setContentDescription(offer == null ? null\n"
                                + "                                                : label.getText() + "
                                + "SpokenJoin.of(getContext()).sentences + offer);"));
        assertTrue(bar.contains("final CharSequence offer = offers.get(tab);"));
    }

    @Test
    public void atTheLargestTextItStandsAfterTheLabel() throws IOException
    {
        // At 200 % the tabs hide their icons (the kit's .huge), so the dot leaves the pill for the label.
        assertTrue(AirTabBar.dotByLabel(true, true));
        assertFalse(AirTabBar.dotByLabel(true, false));
        assertFalse(AirTabBar.dotByLabel(false, true));
        assertFalse(AirTabBar.dotByLabel(false, false));
        final String bar = new String(Files.readAllBytes(Paths.get(
                "src/main/java/com/zoffcc/applications/trifa/AirTabBar.java")), StandardCharsets.UTF_8)
                .replace("\r\n", "\n");
        assertTrue(bar.contains("label.setCompoundDrawablesRelative(null, null, dotByLabel(offered, huge) ? labelDot() "
                                + ": null, null);"));
        assertTrue("the offer moves it", bar.contains("offered = offer != null;\n            showLabelDot();"));
        assertTrue("the size of the bar moves it", bar.contains("this.huge = huge;"));
        assertTrue(bar.contains("            }\n            showLabelDot();\n            paintOnBars();\n"
                                + "        }\n    }\n}"));
        // The same dot as on the icon: ink, the size of a dot.
        assertTrue(bar.contains("labelDot.setShape(GradientDrawable.OVAL);"));
        assertTrue(bar.contains("labelDot.setColor(AirUi.color(getContext(), R.color.kq_ink));"));
        assertTrue(bar.contains("final int side = res.getDimensionPixelSize(R.dimen.kq_size_dot);"));
    }
}
