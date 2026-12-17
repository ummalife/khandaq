package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C05 viewer; DECISIONS-W1): the viewers are black up to the top edge, the status bar on their
 * ground with light icons, and under the sender stands when the item was sent as the kit writes it: the day, the
 * middle dot, the time.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class ViewerTopKitTest
{
    @Test
    public void the_date_is_the_day_and_the_time_apart_by_the_middle_dot()
    {
        assertEquals("Today" + AirForward.DOT + "08:12", ChatMediaHelper.whenOf("Today", "08:12"));
        assertEquals("08:12", ChatMediaHelper.whenOf("", "08:12"));
    }

    @Test
    public void the_status_bar_takes_the_viewers_ground()
    {
        final Activity screen = Robolectric.buildActivity(Activity.class).setup().get();
        final android.widget.FrameLayout root = new android.widget.FrameLayout(screen);
        final int ground = android.graphics.Color.rgb(1, 2, 3);
        root.setBackgroundColor(ground);
        screen.setContentView(root);
        ChatMediaHelper.darkStatusBar(screen);
        assertEquals(ground, screen.getWindow().getStatusBarColor());
    }

    @Test
    public void every_viewer_takes_it_through_its_overlay() throws IOException
    {
        final String helper = new String(Files.readAllBytes(
                Paths.get("src/main/java/com/zoffcc/applications/trifa/ChatMediaHelper.java")), StandardCharsets.UTF_8);
        final int bind = helper.indexOf("static void bindMediaOverlay(final android.app.Activity activity)");
        assertTrue(helper.indexOf("darkStatusBar(activity);", bind) > bind);
        assertTrue(helper.contains("dateView.setText(overlayWhen(activity, timestampMillis));"));
    }
}
