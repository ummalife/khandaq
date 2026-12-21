package org.khandaq.messenger.oldandroid;

import android.content.pm.ActivityInfo;
import android.content.pm.ComponentInfo;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.graphics.Color;

import org.junit.Test;
import org.khandaq.messenger.R;
import org.robolectric.RuntimeEnvironment;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import androidx.core.graphics.ColorUtils;

import static org.junit.Assert.assertEquals;

/**
 * KHANDAQ (21.12.2026): the navigation bar the theme gives the window of each screen of the manifest, by day and by
 * night: the surface, as its status bar, with buttons that can be seen on it. It was black by day too under every screen
 * that paints no bar of its own. A few windows keep the platform's bar, and the crop has its own.
 */
public class NavigationBarsTest extends OnOldAndroid
{
    private static final Set<String> PLATFORMS = new HashSet<>(Arrays.asList(
            "StartMainActivityWrapper", "CallingActivity", "AirCallStageHarnessActivity", "ImageviewerActivity_SD",
            "MediaViewerActivity", "PdfViewerActivity", "MediaSendPreviewActivity", "PhotoMarkupActivity"));
    private static final int[] BARS = {
            android.R.attr.statusBarColor, android.R.attr.navigationBarColor, android.R.attr.windowLightNavigationBar};
    private static final int STATUS_BAR = 0;
    private static final int BAR = 1;
    private static final int DARK_BUTTONS = 2;
    private static final double LIGHT = 0.5;

    @Test
    public void the_theme_gives_every_screen_a_bar_its_buttons_can_be_seen_on() throws Exception
    {
        start(null, "en-US");
        for (final boolean night : new boolean[]{false, true})
        {
            RuntimeEnvironment.setQualifiers(night ? "+night" : "+notnight");
            final Map<String, Throwable> failed = new TreeMap<>();
            for (final ComponentInfo info : ours(PackageManager.GET_ACTIVITIES))
            {
                final int theme = ((ActivityInfo) info).getThemeResource();
                // LinkActivity and the debug build's own, which show nothing: a theme of the platform.
                if ("android".equals(app().getResources().getResourcePackageName(theme)))
                {
                    continue;
                }
                try
                {
                    look(info.name.substring(info.name.lastIndexOf('.') + 1), theme, night);
                }
                catch (AssertionError e)
                {
                    failed.put(info.name + (night ? " by night" : " by day"), e);
                }
            }
            none(failed);
        }
    }

    private static void look(final String name, final int resource, final boolean night)
    {
        // Black, or what Android 14 takes for a bar the app has said nothing about.
        final TypedArray nothingSaid = window(R.style.Theme_AppCompat_NoActionBar);
        final int platforms = nothingSaid.getColor(BAR, Color.BLACK);
        nothingSaid.recycle();
        final TypedArray window = window(resource);
        final int status = window.getColor(STATUS_BAR, Color.BLACK);
        final int bar = window.getColor(BAR, platforms);
        final boolean darkButtons = window.getBoolean(DARK_BUTTONS, false);
        window.recycle();
        if (PLATFORMS.contains(name))
        {
            assertEquals("the platform's bar", hex(platforms), hex(bar));
        }
        else if (name.equals("AvatarCropActivity"))
        {
            assertEquals("the bar", hex(app().getColor(R.color.ucrop_color_widget_background)), hex(bar));
        }
        else
        {
            assertEquals("the surface", hex(app().getColor(R.color.kq_surface)), hex(bar));
            assertEquals("the bar at the top", hex(status), hex(bar));
            assertEquals("dark buttons", !night, darkButtons);
        }
        assertEquals("the buttons can be seen", ColorUtils.calculateLuminance(bar) > LIGHT, darkButtons);
    }

    /** What the window takes from its theme (PhoneWindow.generateLayout). */
    private static TypedArray window(final int resource)
    {
        final Resources.Theme theme = app().getResources().newTheme();
        theme.applyStyle(resource, true);
        return theme.obtainStyledAttributes(BARS);
    }

    private static String hex(final int colour)
    {
        return Integer.toHexString(colour);
    }
}
